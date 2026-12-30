//! [`SqlMemoryStore`]: a bank in SQLite in the Rust-native layout (schema 6).
//!
//! Text is stored once ([`super::text`]): an id, a word or a stretch of a chat is the number of a row of `memory_text` wherever it is said. So is
//! a vector ([`super::vectors`]). Who holds what is a packed list ([`super::lists`]). A record's body is its `postcard` encoding (compact binary,
//! not JSON) with those numbers in it ([`super::rows`]), and everything a query needs is a typed column, which the body does not repeat: the
//! kind, the relation, the stage and the status are small integers (`code()` of the enum), the weight is a real, `clerk` marks the six
//! clerk-made kinds. Rows are append-only except queue entries, lists and the revision, so the rowid of the Nth row written is N and "what was
//! added since" is a rowid range. A commit is one transaction that inserts only the mutation's rows and bumps the revision; it reads the
//! revision and the rows the mutation names, by key, never the bank. The store holds no decoded copy of the bank, and recall reads it by key
//! ([`super::reading`]).
//!
//! The file is in WAL mode with `synchronous=NORMAL` (a commit is one append, not two syncs), and every statement is prepared once per
//! connection.
//! A bank of another layout is not migrated (pre-1.0): a writer sets the file of an older one aside and starts an empty bank, and a read-only
//! open is refused.
//! JSON is only the export format: `read_raw` writes the rows as the JSON bodies Kotlin decodes.

use super::codec::{decode_vector, encode_vector_int8};
use super::lists::{OF_EPISODE, OF_TERM};
use super::model::*;
use super::reading::Reading;
use super::rows::{corrupt, Row};
use super::terms::{memory_index_terms, memory_query_terms, tag_words};
use super::text::{hash_after, text_key, Name, Texts};
use super::vectors;
use crate::recall::bm25::Lengths;
use rusqlite::{
    params, params_from_iter, Connection, OptionalExtension, Transaction, TransactionBehavior,
};
use serde::Serialize;
use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

/// How many rows are read at once by a read of a whole table.
const ROW_PAGE: usize = 256;

/// SQLite caps the variables of one statement: ask in chunks of this many ids.
const ID_CHUNK: usize = 500;
/// Vectors read back at a time.
const VECTOR_PAGE: usize = 1_000;

/// The DDL of the Rust-native layout, in creation order, but for the lists and the graph of tags ([`ddl`]). `memory_text` holds every string
/// once, and `memory_text_hash` finds it; an `id` or a `space` in another table is the number of its row. A link is found by the hash of its id
/// (`key`). Bodies are `postcard` blobs; `kind`, `relation`, `stage` and `status` are the `code()` of the enum; `clerk` is 1 for the six
/// clerk-made kinds. The partial index on `created_at` serves `recent_clerk_nodes` (newest first, stops at the page);
/// `memory_edge_relation_to` serves the relation reads. `memory_mark` says what the bank's memories were at each commit
/// ([`Reading::mark`]).
pub const SCHEMA: &[&str] = &[
    "CREATE TABLE memory_meta (\n    key TEXT NOT NULL PRIMARY KEY,\n    value TEXT NOT NULL\n) WITHOUT ROWID",
    "CREATE TABLE memory_mark (\n    n INTEGER PRIMARY KEY,\n    mark INTEGER NOT NULL\n)",
    "CREATE TABLE memory_text (\n    n INTEGER PRIMARY KEY,\n    start INTEGER,\n    text NOT NULL\n)",
    "CREATE TABLE memory_text_hash (\n    hash INTEGER NOT NULL,\n    n INTEGER NOT NULL,\n    PRIMARY KEY (hash, n)\n) WITHOUT ROWID",
    "CREATE TABLE memory_episode (\n    id INTEGER NOT NULL UNIQUE,\n    source_session_id INTEGER NOT NULL,\n    body BLOB NOT NULL\n)",
    "CREATE INDEX memory_episode_source ON memory_episode(source_session_id)",
    "CREATE TABLE memory_section (\n    id INTEGER NOT NULL UNIQUE,\n    episode_id INTEGER NOT NULL,\n    body BLOB NOT NULL\n)",
    "CREATE INDEX memory_section_episode ON memory_section(episode_id)",
    "CREATE TABLE memory_node (\n    id INTEGER NOT NULL UNIQUE,\n    kind INTEGER NOT NULL,\n    clerk INTEGER NOT NULL,\n    created_at INTEGER NOT NULL,\n    body BLOB NOT NULL\n)",
    "CREATE INDEX memory_node_recent ON memory_node(created_at) WHERE clerk = 1",
    "CREATE TABLE memory_edge (\n    key INTEGER NOT NULL,\n    from_id INTEGER NOT NULL,\n    to_id INTEGER NOT NULL,\n    relation INTEGER NOT NULL,\n    weight REAL NOT NULL,\n    body BLOB NOT NULL\n)",
    "CREATE INDEX memory_edge_key ON memory_edge(key)",
    "CREATE INDEX memory_edge_from ON memory_edge(from_id)",
    "CREATE INDEX memory_edge_to ON memory_edge(to_id)",
    "CREATE INDEX memory_edge_relation_to ON memory_edge(relation, to_id)",
    "CREATE TABLE memory_queue (\n    id TEXT NOT NULL PRIMARY KEY,\n    sequence INTEGER NOT NULL UNIQUE,\n    status INTEGER NOT NULL,\n    body BLOB NOT NULL\n)",
    "CREATE INDEX memory_queue_status ON memory_queue(status, sequence)",
    "CREATE TABLE memory_vector (\n    space INTEGER NOT NULL,\n    node_id INTEGER NOT NULL,\n    text_hash INTEGER NOT NULL,\n    v INTEGER NOT NULL,\n    PRIMARY KEY (space, node_id)\n) WITHOUT ROWID",
    "CREATE TABLE memory_vector_bytes (\n    v INTEGER PRIMARY KEY,\n    space INTEGER NOT NULL,\n    bytes BLOB NOT NULL\n)",
    "CREATE TABLE memory_vector_key (\n    key INTEGER NOT NULL,\n    v INTEGER NOT NULL,\n    PRIMARY KEY (key, v)\n) WITHOUT ROWID",
];

/// Every statement that makes an empty bank.
pub fn ddl() -> Vec<String> {
    let lists = [OF_TERM, OF_EPISODE].map(|l| l.ddl());
    let own = SCHEMA.iter().map(|s| s.to_string());
    own.chain(lists).chain(super::tags::ddl()).collect()
}

/// The schema version in `PRAGMA user_version`: 6 stores every vector once and packs its lists. No bank of another version is read.
pub const SCHEMA_VERSION: i64 = 6;

/// Pragmas of a writable connection: WAL, one sync per checkpoint rather than per commit, temp tables in memory, a 16 MiB page cache.
const PRAGMAS: &str = "PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL; PRAGMA temp_store = MEMORY; PRAGMA cache_size = -16384";
/// Prepared statements kept per connection.
const STATEMENT_CACHE: usize = 128;

/// A bank's rows as the stored JSON bodies, in insertion order (see [`SqlMemoryStore::read_raw`]).
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct RawRows {
    pub revision: i64,
    pub episodes: Vec<String>,
    pub sections: Vec<String>,
    pub nodes: Vec<String>,
    pub edges: Vec<String>,
    /// Every tag's list of the memories that hold it ([`MemoryTagged`]).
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
    /// The bank's file; none for a bank in memory.
    path: Option<PathBuf>,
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

/// Moves a bank of an older schema N, with its WAL files, to `<name>.schemaN`, so a writer starts an empty bank in its place. Nothing is
/// migrated and nothing is deleted. An earlier set-aside file is never overwritten: the bank is then left where it is and refused. Readers move
/// nothing.
fn set_older_bank_aside(path: &Path) -> Result<()> {
    // Two openers of one path must not both move it: the second would move the first's new bank.
    static MOVING: std::sync::Mutex<()> = std::sync::Mutex::new(());
    let _moving = MOVING.lock().unwrap_or_else(|p| p.into_inner());
    if !path.is_file() {
        return Ok(());
    }
    let version: i64 =
        Connection::open(path)?.query_row("PRAGMA user_version", [], |r| r.get(0))?;
    let aside = format!(".schema{version}");
    if !(1..SCHEMA_VERSION).contains(&version) || beside(path, &aside).exists() {
        return Ok(());
    }
    for suffix in ["-wal", "-shm", ""] {
        let from = beside(path, suffix);
        if from.exists() {
            std::fs::rename(from, beside(path, &format!("{aside}{suffix}")))?;
        }
    }
    Ok(())
}

/// The file whose name is `path`'s with `suffix` after it.
fn beside(path: &Path, suffix: &str) -> PathBuf {
    let mut name = path.as_os_str().to_owned();
    name.push(suffix);
    name.into()
}

/// A record as the JSON the export format carries (what Kotlin decodes).
fn to_json<T: Serialize>(record: &T) -> Result<String> {
    serde_json::to_string(record).map_err(|e| MemoryError::Invalid(e.to_string()))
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
        set_older_bank_aside(path)?;
        let conn = Connection::open(path)?;
        conn.execute_batch(PRAGMAS)?;
        // Readers of the same file (recall, whole-bank reads) hold a read lock for a moment: wait for it rather than fail the commit.
        conn.busy_timeout(std::time::Duration::from_secs(5))?;
        Self::from_connection(conn, allow_external_references, Some(path))
    }

    /// Opens an existing bank read-only: a missing file is an error, nothing is created, and no write can happen
    /// through the store (a commit fails). For readers that share the file with another writer.
    pub fn open_read_only(path: &Path, allow_external_references: bool) -> Result<Self> {
        let conn = Connection::open_with_flags(
            path,
            rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY | rusqlite::OpenFlags::SQLITE_OPEN_NO_MUTEX,
        )?;
        // Kotlin writes the same file: wait for its lock rather than fail the recall.
        conn.busy_timeout(std::time::Duration::from_secs(5))?;
        Self::from_connection(conn, allow_external_references, Some(path))
    }

    /// A bank in memory (tests, previews).
    pub fn in_memory(allow_external_references: bool) -> Result<Self> {
        let conn = Connection::open_in_memory()?;
        conn.execute_batch("PRAGMA synchronous = NORMAL; PRAGMA temp_store = MEMORY")?;
        Self::from_connection(conn, allow_external_references, None)
    }

    fn from_connection(
        conn: Connection,
        allow_external_references: bool,
        path: Option<&Path>,
    ) -> Result<Self> {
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
                for ddl in ddl() {
                    tx.execute_batch(&ddl)?;
                }
                tx.commit()?;
                conn.execute_batch(&format!("PRAGMA user_version = {SCHEMA_VERSION}"))?;
            }
        } else if version < SCHEMA_VERSION {
            return Err(MemoryError::Corrupt(format!(
                "this bank is of schema {version}, an older layout; this app reads schema {SCHEMA_VERSION} and nothing is migrated. Opened for writing, it is set aside as a file ending in .schema{version}, unless there already is one"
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
            path: path.map(Path::to_path_buf),
        })
    }

    /// The bank's file; none for a bank in memory.
    pub(crate) fn path(&self) -> Option<&Path> {
        self.path.as_deref()
    }

    /// The file beside the bank's own whose name ends in `suffix`; none for a bank in memory.
    pub(crate) fn beside(&self, suffix: &str) -> Option<PathBuf> {
        self.path().map(|p| beside(p, suffix))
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

    /// The records `rest` (SQL, what comes after the table) asks for.
    pub(super) fn records<T: Row>(
        texts: &Texts<'_>,
        rest: &str,
        args: &[&dyn rusqlite::ToSql],
    ) -> Result<Vec<T>> {
        let mut out = Vec::new();
        Self::each_record(texts, rest, args, |record| {
            out.push(record);
            Ok(())
        })?;
        Ok(out)
    }

    pub(super) fn each_record<T: Row>(
        texts: &Texts<'_>,
        rest: &str,
        args: &[&dyn rusqlite::ToSql],
        mut visit: impl FnMut(T) -> Result<()>,
    ) -> Result<()> {
        let sql = format!("SELECT {} FROM {} {rest}", T::COLUMNS, T::TABLE);
        let mut stmt = texts.conn.prepare_cached(&sql)?;
        let mut rows = stmt.query(args)?;
        while let Some(row) = rows.next()? {
            visit(T::unpack(row, texts)?)?;
        }
        Ok(())
    }

    /// Every record of a table as the export JSON.
    fn json_records<T: Row + Serialize>(texts: &Texts<'_>, rest: &str) -> Result<Vec<String>> {
        let mut out = Vec::new();
        Self::each_record(texts, rest, &[], |record: T| {
            out.push(to_json(&record)?);
            Ok(())
        })?;
        Ok(out)
    }

    /// The records whose `column` is one of `keys` and that `wanted` (SQL) keeps, each with its row's number, in no particular order.
    fn rows_in<T: Row, K: rusqlite::ToSql>(
        texts: &Texts<'_>,
        column: &str,
        keys: &[K],
        wanted: &str,
    ) -> Result<Vec<(i64, T)>> {
        let mut out = Vec::new();
        for chunk in keys.chunks(ID_CHUNK) {
            let sql = format!(
                "SELECT {}, rowid AS place FROM {} WHERE {column} IN ({}) AND {wanted}",
                T::COLUMNS,
                T::TABLE,
                placeholders(chunk.len())
            );
            let mut stmt = texts.conn.prepare_cached(&sql)?;
            let mut rows = stmt.query(params_from_iter(chunk.iter()))?;
            while let Some(row) = rows.next()? {
                out.push((row.get("place")?, T::unpack(row, texts)?));
            }
        }
        Ok(out)
    }

    /// The records whose `column` is one of `keys`.
    fn records_in<T: Row, K: rusqlite::ToSql>(
        texts: &Texts<'_>,
        column: &str,
        keys: &[K],
    ) -> Result<Vec<T>> {
        let rows = Self::rows_in(texts, column, keys, "1")?;
        Ok(rows.into_iter().map(|(_, record)| record).collect())
    }

    /// The memories named `names` that `wanted` (SQL) keeps, in the order the bank wrote them.
    fn nodes_as_written(
        texts: &Texts<'_>,
        names: &[Name],
        wanted: &str,
    ) -> Result<Vec<MemoryNode>> {
        let mut rows = Self::rows_in(texts, "id", names, wanted)?;
        rows.sort_unstable_by_key(|(place, _)| *place);
        Ok(rows.into_iter().map(|(_, node)| node).collect())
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
            fn all<T: Row>(texts: &Texts<'_>) -> Result<Vec<Arc<T>>> {
                let records = SqlMemoryStore::records(texts, "ORDER BY rowid", &[])?;
                Ok(records.into_iter().map(Arc::new).collect())
            }
            Ok(MemorySnapshot {
                revision: Self::revision_of(conn)?,
                episodes: all(texts)?,
                sections: all(texts)?,
                nodes: all(texts)?,
                edges: all(texts)?,
                tagged: super::tags::snapshot(texts)?,
                queue: Self::records(texts, "ORDER BY sequence", &[])?,
            })
        })()
        .map_err(wrap)
    }

    fn episode_at(texts: &Texts<'_>, rowid: i64) -> Result<Option<String>> {
        let ids = Self::strings(
            texts,
            "SELECT id FROM memory_episode WHERE rowid = ?",
            &[&rowid],
        )?;
        Ok(ids.into_iter().next())
    }

    /// The whole bank's rows as the stored JSON bodies, undecoded. Everything is read in one transaction, so the revision names exactly the rows
    /// returned even while another connection commits.
    pub fn read_raw(&self) -> Result<RawRows> {
        let conn = self.lock();
        let tx = conn.unchecked_transaction()?;
        let texts = &Texts::new(&tx);
        let revision = Self::revision_of(&tx)?;
        texts.hold_all()?;
        let written = "ORDER BY rowid";
        Ok(RawRows {
            revision,
            episodes: Self::json_records::<MemoryEpisode>(texts, written)?,
            sections: Self::json_records::<MemorySection>(texts, written)?,
            nodes: Self::json_records::<MemoryNode>(texts, written)?,
            edges: Self::json_records::<MemoryEdge>(texts, written)?,
            tagged: super::tags::lists(texts)?
                .iter()
                .map(to_json)
                .collect::<Result<_>>()?,
            queue: Self::json_records::<MemoryQueueEntry>(texts, "ORDER BY sequence")?,
        })
    }

    /// The memories with these ids, in no particular order; unknown ids are skipped.
    pub fn nodes_by_ids(&self, ids: &[MemoryNodeId]) -> Result<Vec<MemoryNode>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let names = texts.find_all(values(ids, |i| &i.value))?;
        Self::records_in(&texts, "id", &names)
    }

    /// Up to `limit` links that start or end at `id`, oldest first.
    pub fn edges_touching(&self, id: &MemoryNodeId, limit: usize) -> Result<Vec<MemoryEdge>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let Some(name) = texts.find(&id.value)? else {
            return Ok(Vec::new());
        };
        Self::records(
            &texts,
            "WHERE from_id = ?1 OR to_id = ?1 ORDER BY rowid LIMIT ?2",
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
        for term in texts.find_all(values(terms, |t| t))? {
            for node in OF_TERM.names(&conn, term)? {
                *hits.entry(node).or_insert(0) += 1;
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
        let mut names: BTreeSet<Name> = BTreeSet::new();
        names.extend(texts.find_all(values(ids, |i| &i.value))?);
        for term in texts.find_all(values(terms, |t| t))? {
            names.extend(OF_TERM.names(&conn, term)?);
        }
        let names: Vec<Name> = names.into_iter().collect();
        Self::nodes_as_written(&texts, &names, "clerk = 1")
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
        let texts = Texts::new(&conn);
        let Some(name) = texts.find(&episode.value)? else {
            return Ok(Vec::new());
        };
        let kinds: Vec<String> = kinds.iter().map(|k| k.code().to_string()).collect();
        let wanted = format!("kind IN ({})", kinds.join(","));
        Self::nodes_as_written(&texts, &OF_EPISODE.names(&conn, name)?, &wanted)
    }

    /// Reads the records that `wanted` (SQL) keeps, in the order they were written. A page is read at a time and forgotten.
    fn each<T: Row>(&self, wanted: &str, mut visit: impl FnMut(T)) -> Result<()> {
        let sql = format!(
            "SELECT {}, rowid AS place FROM {} WHERE rowid > ?1 AND {wanted} ORDER BY rowid LIMIT {ROW_PAGE}",
            T::COLUMNS,
            T::TABLE
        );
        let mut after = 0i64;
        loop {
            let conn = self.lock();
            let texts = Texts::new(&conn);
            let mut stmt = conn.prepare_cached(&sql)?;
            let mut rows = stmt.query([after])?;
            let mut read = 0;
            while let Some(row) = rows.next()? {
                after = row.get("place")?;
                read += 1;
                visit(T::unpack(row, &texts)?);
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
        self.each(&wanted, visit)
    }

    /// Every link of `relations`, in the order they were written.
    pub fn each_edge(
        &self,
        relations: &[MemoryRelationKind],
        visit: impl FnMut(MemoryEdge),
    ) -> Result<()> {
        let relations: Vec<String> = relations.iter().map(|r| r.code().to_string()).collect();
        let wanted = format!("+relation IN ({})", relations.join(","));
        self.each(&wanted, visit)
    }

    /// Every episode, in the order they were written.
    pub fn each_episode(&self, visit: impl FnMut(MemoryEpisode)) -> Result<()> {
        self.each("1", visit)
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
        let held = Self::records_in::<MemoryEdge, _>(&Texts::new(&conn), "key", &keys)?;
        Ok(held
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
        Self::records(
            &Texts::new(&self.lock()),
            "WHERE relation = ?1 AND weight >= ?2 ORDER BY rowid",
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
            let touching =
                format!("WHERE relation = ? AND (from_id IN ({marks}) OR to_id IN ({marks}))");
            let code = relation.code();
            let args: Vec<&dyn rusqlite::ToSql> = std::iter::once(&code)
                .chain(chunk)
                .chain(chunk)
                .map(|n| n as &dyn rusqlite::ToSql)
                .collect();
            Self::each_record(&texts, &touching, &args, |edge: MemoryEdge| {
                if seen.insert(edge.id.clone()) {
                    out.push(edge);
                }
                Ok(())
            })?;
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
        Ok(OF_TERM.members(&conn, name)?.len())
    }

    /// A page of clerk-made memories, newest first (`limit` from `offset`). The `created_at` index is
    /// walked from its end and stops at the page.
    pub fn recent_clerk_nodes(&self, limit: usize, offset: usize) -> Result<Vec<MemoryNode>> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        Self::records(
            &Texts::new(&self.lock()),
            "WHERE clerk = 1 ORDER BY created_at DESC, id LIMIT ?1 OFFSET ?2",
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
        Self::records(
            &texts,
            "WHERE clerk = 1 AND NOT EXISTS \
             (SELECT 1 FROM memory_vector WHERE memory_vector.space = ?1 AND memory_vector.node_id = memory_node.id) LIMIT ?2",
            &[&space, &(limit as i64)],
        )
    }

    /// The episodes made by this source session.
    pub fn episodes_by_source(&self, source_session_id: &str) -> Result<Vec<MemoryEpisode>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let source = texts.find(source_session_id)?;
        Self::records(
            &texts,
            "WHERE source_session_id = ? ORDER BY rowid",
            &[&source],
        )
    }

    /// The episodes with these ids, unknown ids skipped.
    pub fn episodes_by_ids(&self, ids: &[MemoryEpisodeId]) -> Result<Vec<MemoryEpisode>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let names = texts.find_all(values(ids, |i| &i.value))?;
        Self::records_in(&texts, "id", &names)
    }

    /// The sections with these ids, unknown ids skipped.
    pub fn sections_by_ids(&self, ids: &[MemorySectionId]) -> Result<Vec<MemorySection>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let names = texts.find_all(values(ids, |i| &i.value))?;
        Self::records_in(&texts, "id", &names)
    }

    /// The sections of `episode`, in the order they were written.
    pub fn sections_in_episode(&self, episode: &MemoryEpisodeId) -> Result<Vec<MemorySection>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        match texts.find(&episode.value)? {
            Some(name) => Self::records(&texts, "WHERE episode_id = ? ORDER BY rowid", &[&name]),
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
        let tags = format!(
            "kind IN ({}, {})",
            MemoryNodeKind::NounTag.code(),
            MemoryNodeKind::VerbTag.code()
        );
        let mut seen = HashSet::new();
        let mut out = Vec::new();
        for word in words {
            let mut found: Vec<MemoryNode> = Vec::new();
            // The tag of exactly this text, which may have no word long enough to be indexed.
            if let Some(name) = texts.find(&super::tags::tag_id(word))? {
                found.extend(Self::records_in(&texts, "id", &[name])?);
            }
            // Every other tag it names holds each of its words, so the longest finds them all.
            let longest = memory_query_terms(word)
                .into_iter()
                .max_by_key(|term| term.len());
            if let Some(name) = longest.map(|t| texts.find(&t)).transpose()?.flatten() {
                let holding = OF_TERM.names(&conn, name)?;
                let holding = Self::nodes_as_written(&texts, &holding, &tags)?;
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
        Self::records(
            &Texts::new(&self.lock()),
            "WHERE status = ? ORDER BY sequence",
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
            && Self::episode_at(&texts, counted as i64)?.as_deref()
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
        let mut stmt = conn.prepare_cached(
            "SELECT node_id, text_hash, bytes FROM memory_vector JOIN memory_vector_bytes USING (v) \
             WHERE memory_vector.space = ?1 AND node_id > ?2 ORDER BY node_id LIMIT ?3",
        )?;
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
            let sql = format!(
                "SELECT node_id, text_hash, bytes FROM memory_vector JOIN memory_vector_bytes USING (v) \
                 WHERE memory_vector.space = ? AND node_id IN ({})",
                placeholders(chunk.len())
            );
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
        let edges = Self::records_in::<MemoryEdge, _>(&texts, "key", &edge_keys)?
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
        let mut slice_queue: Vec<MemoryQueueEntry> = Self::records_in(&texts, "id", &queue_ids)?;
        let sequences: Vec<i64> = m.queue_upserts.iter().map(|q| q.sequence).collect();
        for entry in Self::records_in::<MemoryQueueEntry, _>(&texts, "sequence", &sequences)? {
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

fn write_lengths(tx: &Connection, lengths: Lengths) -> Result<()> {
    tx.prepare_cached("INSERT OR REPLACE INTO memory_meta(key, value) VALUES (?, ?)")?
        .execute(params![
            LENGTHS,
            format!("{} {} {}", lengths.documents, lengths.text, lengths.meta)
        ])?;
    Ok(())
}

/// What the memories of the bank are, after the commits so far: `memory_mark` gets one more row, made from the one before and `added`. Two banks
/// with the same mark in the same row have the same memories, links and lists up to there, under the same numbers.
fn write_mark(conn: &Connection, added: i64) -> Result<()> {
    let last: Option<i64> = conn
        .prepare_cached("SELECT mark FROM memory_mark ORDER BY n DESC LIMIT 1")?
        .query_row([], |r| r.get(0))
        .optional()?;
    let mark = hash_after(last.unwrap_or_default(), &added.to_le_bytes());
    conn.prepare_cached("INSERT INTO memory_mark(mark) VALUES (?)")?
        .execute([mark])?;
    Ok(())
}

fn write_vectors(texts: &Texts<'_>, space: &str, saved: &[StoredVector]) -> Result<()> {
    let conn = texts.conn;
    let space = texts.put(space)?;
    let mut held =
        conn.prepare_cached("SELECT v FROM memory_vector WHERE space = ? AND node_id = ?")?;
    let mut insert = conn.prepare_cached(
        "INSERT OR REPLACE INTO memory_vector(space, node_id, text_hash, v) VALUES (?, ?, ?, ?)",
    )?;
    let mut replaced: BTreeSet<i64> = BTreeSet::new();
    for vector in saved {
        let node = texts.put_id(&vector.node_id)?;
        let v = vectors::put(conn, space, &encode_vector_int8(&vector.vector))?;
        let before: Option<i64> = held.query_row([space, node], |r| r.get(0)).optional()?;
        insert.execute(params![space, node, vector.text_hash, v])?;
        replaced.extend(before.filter(|b| *b != v));
    }
    if !replaced.is_empty() {
        // Whatever was made from the vectors before is of another bank now: no mark it was made under is left.
        let last: i64 = conn
            .query_row(
                "SELECT mark FROM memory_mark ORDER BY n DESC LIMIT 1",
                [],
                |r| r.get(0),
            )
            .optional()?
            .unwrap_or_default();
        conn.execute("DELETE FROM memory_mark", [])?;
        write_mark(conn, last)?;
    }
    vectors::drop_unnamed(conn, replaced)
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
    let mut added = 0;
    for n in &m.nodes_to_add {
        let body = n.pack(texts)?;
        let id = texts.put_id(&n.id.value)?;
        added = hash_after(hash_after(added, &id.to_le_bytes()), n.id.value.as_bytes());
        added = hash_after(added, &body);
        if n.kind.is_clerk_memory() {
            lengths = lengths.with(n);
            for word in memory_index_terms(n) {
                OF_TERM.add(tx, texts.put(&word)?, id)?;
            }
        }
        for episode in &n.source_episode_ids {
            OF_EPISODE.add(tx, texts.put_id(&episode.value)?, id)?;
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
    write_lengths(tx, lengths)?;
    for e in &m.edges_to_add {
        let body = e.pack(texts)?;
        let (from, to) = (texts.put_id(&e.from.value)?, texts.put_id(&e.to.value)?);
        for part in [&from.to_le_bytes()[..], &to.to_le_bytes(), &body] {
            added = hash_after(added, part);
        }
        tx.prepare_cached(
            "INSERT INTO memory_edge(key, from_id, to_id, relation, weight, body) VALUES (?, ?, ?, ?, ?, ?)",
        )?
        .execute(params![
            text_key(&e.id.value),
            from,
            to,
            e.relation.code(),
            f64::from(e.weight),
            body
        ])?;
    }
    added = hash_after(added, &super::tags::write(texts, canonical)?.to_le_bytes());
    if added != hash_after(0, &0i64.to_le_bytes()) {
        write_mark(tx, added)?;
    }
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
