//! [`SqlMemoryStore`]: a bank in SQLite, the same file the Kotlin `SqlMemoryStore` reads and writes.
//!
//! The schema is `Memory.sq` verbatim (nine tables; `PRAGMA user_version` 1, as SQLDelight sets it).
//! Rows are append-only except queue entries and the revision, so the rowid of the Nth row written is
//! N and "what was added since" is a rowid range. A commit is one transaction that inserts only the
//! mutation's rows and bumps the revision; it reads the revision and the rows the mutation names, by
//! key, never the bank. The store holds no decoded copy of the bank (see [`super::budget`]).

use super::codec::{cmp_utf16, decode_vector, encode_vector, java_string_hash};
use super::model::*;
use super::terms::memory_index_terms;
use rusqlite::{params, params_from_iter, Connection, OptionalExtension};
use serde::de::DeserializeOwned;
use serde::Serialize;
use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};
use std::path::Path;
use std::sync::{Arc, Mutex};

/// SQLite caps the variables of one statement: ask in chunks of this many ids.
const ID_CHUNK: usize = 500;
/// Vectors read back at a time.
const VECTOR_PAGE: usize = 1_000;

/// The DDL of `Memory.sq`, in file order.
pub const SCHEMA: &[&str] = &[
    "CREATE TABLE memory_meta (\n    key TEXT NOT NULL PRIMARY KEY,\n    value TEXT NOT NULL\n)",
    "CREATE TABLE memory_episode (\n    id TEXT NOT NULL PRIMARY KEY,\n    project_id TEXT,\n    created_at INTEGER NOT NULL,\n    body TEXT NOT NULL,\n    source_session_id TEXT\n)",
    "CREATE INDEX memory_episode_source ON memory_episode(source_session_id)",
    "CREATE TABLE memory_section (\n    id TEXT NOT NULL PRIMARY KEY,\n    episode_id TEXT NOT NULL,\n    body TEXT NOT NULL\n)",
    "CREATE INDEX memory_section_episode ON memory_section(episode_id)",
    "CREATE TABLE memory_node (\n    id TEXT NOT NULL PRIMARY KEY,\n    kind TEXT NOT NULL,\n    text TEXT NOT NULL,\n    created_at INTEGER NOT NULL,\n    body TEXT NOT NULL\n)",
    "CREATE INDEX memory_node_kind ON memory_node(kind)",
    "CREATE TABLE memory_edge (\n    id TEXT NOT NULL PRIMARY KEY,\n    from_id TEXT NOT NULL,\n    to_id TEXT NOT NULL,\n    relation TEXT NOT NULL,\n    body TEXT NOT NULL\n)",
    "CREATE INDEX memory_edge_from ON memory_edge(from_id)",
    "CREATE INDEX memory_edge_to ON memory_edge(to_id)",
    "CREATE INDEX memory_edge_relation ON memory_edge(relation)",
    "CREATE TABLE memory_queue (\n    id TEXT NOT NULL PRIMARY KEY,\n    sequence INTEGER NOT NULL UNIQUE,\n    episode_id TEXT NOT NULL,\n    stage TEXT NOT NULL,\n    status TEXT NOT NULL,\n    body TEXT NOT NULL\n)",
    "CREATE TABLE memory_vector (\n    node_id TEXT NOT NULL,\n    space TEXT NOT NULL,\n    text_hash INTEGER NOT NULL,\n    bytes BLOB NOT NULL,\n    PRIMARY KEY (node_id, space)\n)",
    "CREATE TABLE memory_term (\n    term TEXT NOT NULL,\n    node_id TEXT NOT NULL,\n    PRIMARY KEY (term, node_id)\n)",
    "CREATE INDEX memory_term_node ON memory_term(node_id)",
    "CREATE TABLE memory_node_episode (\n    episode_id TEXT NOT NULL,\n    node_id TEXT NOT NULL,\n    PRIMARY KEY (episode_id, node_id)\n)",
    "CREATE INDEX memory_node_episode_node ON memory_node_episode(node_id)",
    "CREATE TABLE memory_declined_condensation (\n    cluster_key TEXT NOT NULL PRIMARY KEY\n)",
];

/// The schema version SQLDelight records in `PRAGMA user_version` (no migrations exist yet).
pub const SCHEMA_VERSION: i64 = 1;

/// Indexes Rust adds on top of `Memory.sq`, created with `IF NOT EXISTS` so a bank Kotlin made (`user_version` 1) gains them
/// on its first writable open and nothing about the schema version changes. `created_at` serves `recent_clerk_nodes`.
const EXTRA_INDEXES: &[&str] =
    &["CREATE INDEX IF NOT EXISTS memory_node_created ON memory_node(created_at DESC, id)"];

const CLERK_KINDS: &str = "('Context', 'NounTag', 'VerbTag', 'Phrase', 'Summary', 'Category')";

/// An extra rule a commit must satisfy, given the slice of the bank the mutation touches
/// (the existing queue entries it collides with and the memories and links it supersedes) and the
/// mutation. Kotlin's one such rule, `requireRewritesShrink`, belongs to consolidation and is
/// installed here by it.
pub type MutationGuard =
    Arc<dyn Fn(&MemorySnapshot, &MemoryStoreMutation) -> Result<()> + Send + Sync>;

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
    pub queue: Vec<String>,
    pub declined_condensations: Vec<String>,
}

/// A bank in SQLite. One instance per database per process: the mutex is what keeps a revision read
/// and the rows read after it consistent.
pub struct SqlMemoryStore {
    conn: Mutex<Connection>,
    allow_external_references: bool,
    guard: Option<MutationGuard>,
}

impl std::fmt::Debug for SqlMemoryStore {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("SqlMemoryStore")
            .field("allow_external_references", &self.allow_external_references)
            .finish()
    }
}

fn corrupt(what: &str, e: impl std::fmt::Display) -> MemoryError {
    MemoryError::Corrupt(format!("{what}: {e}"))
}

fn decode<T: DeserializeOwned>(text: &str) -> Result<T> {
    serde_json::from_str(text).map_err(|e| {
        corrupt(
            "Memory database holds an unreadable record and must be repaired",
            e,
        )
    })
}

fn encode<T: Serialize>(value: &T) -> Result<String> {
    serde_json::to_string(value).map_err(|e| MemoryError::Invalid(e.to_string()))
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
        let conn = Connection::open(path)?;
        // Readers of the same file (recall, whole-bank reads) hold a read lock for a moment: wait for it rather than fail the commit.
        conn.busy_timeout(std::time::Duration::from_secs(5))?;
        Self::from_connection(conn, allow_external_references)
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
        Self::from_connection(conn, allow_external_references)
    }

    /// A bank in memory (tests, previews).
    pub fn in_memory(allow_external_references: bool) -> Result<Self> {
        Self::from_connection(Connection::open_in_memory()?, allow_external_references)
    }

    fn from_connection(conn: Connection, allow_external_references: bool) -> Result<Self> {
        let version: i64 = conn.query_row("PRAGMA user_version", [], |r| r.get(0))?;
        if version == 0 {
            let existing: i64 = conn.query_row(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table'",
                [],
                |r| r.get(0),
            )?;
            if existing == 0 {
                let tx = conn.unchecked_transaction()?;
                for ddl in SCHEMA {
                    tx.execute_batch(ddl)?;
                }
                tx.commit()?;
                conn.execute_batch(&format!("PRAGMA user_version = {SCHEMA_VERSION}"))?;
            }
        } else if version != SCHEMA_VERSION {
            return Err(MemoryError::Corrupt(format!(
                "bank schema version {version} is not {SCHEMA_VERSION}"
            )));
        }
        // A read-only connection cannot create them; the reads still work, only slower.
        if !conn.is_readonly("main")? {
            for ddl in EXTRA_INDEXES {
                conn.execute_batch(ddl)?;
            }
        }
        Ok(Self {
            conn: Mutex::new(conn),
            allow_external_references,
            guard: None,
        })
    }

    /// Installs the extra commit rule (see [`MutationGuard`]).
    pub fn with_guard(mut self, guard: MutationGuard) -> Self {
        self.guard = Some(guard);
        self
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, Connection> {
        self.conn.lock().unwrap_or_else(|p| p.into_inner())
    }

    // ---- reads --------------------------------------------------------------------------------------------

    fn revision_of(conn: &Connection) -> Result<i64> {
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

    fn bodies<T: DeserializeOwned>(
        conn: &Connection,
        sql: &str,
        args: &[&dyn rusqlite::ToSql],
    ) -> Result<Vec<T>> {
        let mut stmt = conn.prepare_cached(sql)?;
        let rows = stmt.query_map(args, |r| r.get::<_, String>(0))?;
        let mut out = Vec::new();
        for row in rows {
            out.push(decode::<T>(&row?)?);
        }
        Ok(out)
    }

    fn bodies_in<T: DeserializeOwned>(
        conn: &Connection,
        sql_prefix: &str,
        ids: &[String],
        tail: &str,
    ) -> Result<Vec<T>> {
        let mut out = Vec::new();
        for chunk in distinct(ids).chunks(ID_CHUNK) {
            let sql = format!("{sql_prefix} ({}) {tail}", placeholders(chunk.len()));
            let mut stmt = conn.prepare(&sql)?;
            let rows = stmt.query_map(params_from_iter(chunk.iter()), |r| r.get::<_, String>(0))?;
            for row in rows {
                out.push(decode::<T>(&row?)?);
            }
        }
        Ok(out)
    }

    fn strings(conn: &Connection, sql: &str, args: &[&dyn rusqlite::ToSql]) -> Result<Vec<String>> {
        let mut stmt = conn.prepare_cached(sql)?;
        let rows = stmt.query_map(args, |r| r.get::<_, String>(0))?;
        Ok(rows.collect::<std::result::Result<Vec<_>, _>>()?)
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
            Ok(MemorySnapshot {
                revision: Self::revision_of(conn)?,
                episodes: Self::bodies::<MemoryEpisode>(
                    conn,
                    "SELECT body FROM memory_episode ORDER BY rowid",
                    &[],
                )?
                .into_iter()
                .map(Arc::new)
                .collect(),
                sections: Self::bodies::<MemorySection>(
                    conn,
                    "SELECT body FROM memory_section ORDER BY rowid",
                    &[],
                )?
                .into_iter()
                .map(Arc::new)
                .collect(),
                nodes: Self::bodies::<MemoryNode>(
                    conn,
                    "SELECT body FROM memory_node ORDER BY rowid",
                    &[],
                )?
                .into_iter()
                .map(Arc::new)
                .collect(),
                edges: Self::bodies::<MemoryEdge>(
                    conn,
                    "SELECT body FROM memory_edge ORDER BY rowid",
                    &[],
                )?
                .into_iter()
                .map(Arc::new)
                .collect(),
                queue: Self::bodies(conn, "SELECT body FROM memory_queue ORDER BY sequence", &[])?,
                declined_condensations: Self::strings(
                    conn,
                    "SELECT cluster_key FROM memory_declined_condensation ORDER BY rowid",
                    &[],
                )?,
            })
        })()
        .map_err(wrap)
    }

    /// The bank as it is now, given `previous` (an earlier read of this same bank). The bank is
    /// add-only, so only the rows added since are decoded and every record `previous` holds is shared.
    /// The result is `previous` itself when the revision has not moved. Equal to [`Self::read`] in content, always.
    pub fn read_since(&self, previous: &Arc<MemorySnapshot>) -> Result<Arc<MemorySnapshot>> {
        let conn = self.lock();
        let revision = Self::revision_of(&conn)?;
        if revision == previous.revision {
            return Ok(previous.clone());
        }
        if revision < previous.revision {
            return Ok(Arc::new(Self::load(&conn)?));
        }
        match Self::tail(&conn, previous, revision)? {
            Some(next) => Ok(Arc::new(next)),
            None => Ok(Arc::new(Self::load(&conn)?)),
        }
    }

    fn id_at_rowid(conn: &Connection, table: &str, rowid: i64) -> Result<Option<String>> {
        Ok(conn
            .query_row(
                &format!("SELECT id FROM {table} WHERE rowid = ?"),
                [rowid],
                |r| r.get(0),
            )
            .optional()?)
    }

    fn tail(
        conn: &Connection,
        previous: &MemorySnapshot,
        revision: i64,
    ) -> Result<Option<MemorySnapshot>> {
        let checks: [(&str, usize, Option<&str>); 4] = [
            (
                "memory_episode",
                previous.episodes.len(),
                previous.episodes.last().map(|e| e.id.value.as_str()),
            ),
            (
                "memory_section",
                previous.sections.len(),
                previous.sections.last().map(|e| e.id.value.as_str()),
            ),
            (
                "memory_node",
                previous.nodes.len(),
                previous.nodes.last().map(|e| e.id.value.as_str()),
            ),
            (
                "memory_edge",
                previous.edges.len(),
                previous.edges.last().map(|e| e.id.value.as_str()),
            ),
        ];
        for (table, count, last) in checks {
            if count > 0 && Self::id_at_rowid(conn, table, count as i64)?.as_deref() != last {
                return Ok(None);
            }
        }
        let after = |table: &str, n: usize| {
            format!("SELECT body FROM {table} WHERE rowid > {n} ORDER BY rowid")
        };
        let mut next = MemorySnapshot {
            revision,
            episodes: previous.episodes.clone(),
            sections: previous.sections.clone(),
            nodes: previous.nodes.clone(),
            edges: previous.edges.clone(),
            queue: Self::bodies(conn, "SELECT body FROM memory_queue ORDER BY sequence", &[])?,
            declined_condensations: Self::strings(
                conn,
                "SELECT cluster_key FROM memory_declined_condensation ORDER BY rowid",
                &[],
            )?,
        };
        next.episodes.extend(
            Self::bodies::<MemoryEpisode>(
                conn,
                &after("memory_episode", previous.episodes.len()),
                &[],
            )?
            .into_iter()
            .map(Arc::new),
        );
        next.sections.extend(
            Self::bodies::<MemorySection>(
                conn,
                &after("memory_section", previous.sections.len()),
                &[],
            )?
            .into_iter()
            .map(Arc::new),
        );
        next.nodes.extend(
            Self::bodies::<MemoryNode>(conn, &after("memory_node", previous.nodes.len()), &[])?
                .into_iter()
                .map(Arc::new),
        );
        next.edges.extend(
            Self::bodies::<MemoryEdge>(conn, &after("memory_edge", previous.edges.len()), &[])?
                .into_iter()
                .map(Arc::new),
        );
        Ok(Some(next))
    }

    /// The bank's rows as the stored JSON bodies, undecoded: the whole bank, or, given where an earlier read of this same bank stopped
    /// ([`RowPosition`]), only the rows added since. Everything is read in one transaction, so the revision names exactly the rows returned
    /// even while another connection commits. The add-only tables are the same bank at the same revision (`unchanged`), a prefix of it
    /// (only the new rows, `whole` false) or, when the earlier read is no longer a prefix (a restore replaced the bank) or is ahead of
    /// it, the whole bank again. The queue and the declined clusters change in place and always come whole.
    pub fn read_raw(&self, previous: Option<&RowPosition>) -> Result<RawRows> {
        let conn = self.lock();
        let tx = conn.unchecked_transaction()?;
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
                        && Self::id_at_rowid(&tx, table, at.count as i64)?.as_deref()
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
        let rows = |table: &str, after: usize| {
            Self::strings(
                &tx,
                &format!("SELECT body FROM {table} WHERE rowid > {after} ORDER BY rowid"),
                &[],
            )
        };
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
            queue: Self::strings(&tx, "SELECT body FROM memory_queue ORDER BY sequence", &[])?,
            declined_condensations: Self::strings(
                &tx,
                "SELECT cluster_key FROM memory_declined_condensation ORDER BY rowid",
                &[],
            )?,
        })
    }

    /// The memories with these ids, in no particular order; unknown ids are skipped.
    pub fn nodes_by_ids(&self, ids: &[MemoryNodeId]) -> Result<Vec<MemoryNode>> {
        let keys: Vec<String> = ids.iter().map(|i| i.value.clone()).collect();
        Self::bodies_in(
            &self.lock(),
            "SELECT body FROM memory_node WHERE id IN",
            &keys,
            "",
        )
    }

    /// Up to `limit` links that start or end at `id`, oldest first.
    pub fn edges_touching(&self, id: &MemoryNodeId, limit: usize) -> Result<Vec<MemoryEdge>> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        Self::bodies(
            &self.lock(),
            "SELECT body FROM memory_edge WHERE from_id = ?1 OR to_id = ?1 ORDER BY rowid LIMIT ?2",
            &[&id.value, &(limit.min(i64::MAX as usize) as i64)],
        )
    }

    /// Up to `limit` clerk-made memories holding the most of these words (see `memory_index_terms`),
    /// best first, ties by id in UTF-16 order: where a word search starts, without reading the bank.
    pub fn candidates_by_terms(&self, terms: &[String], limit: usize) -> Result<Vec<MemoryNodeId>> {
        if terms.is_empty() || limit == 0 {
            return Ok(Vec::new());
        }
        let conn = self.lock();
        let mut hits: BTreeMap<String, i64> = BTreeMap::new();
        for chunk in distinct(terms).chunks(ID_CHUNK) {
            let sql = format!(
                "SELECT node_id, COUNT(*) AS hits FROM memory_term WHERE term IN ({}) GROUP BY node_id ORDER BY hits DESC, node_id LIMIT {}",
                placeholders(chunk.len()),
                limit
            );
            let mut stmt = conn.prepare(&sql)?;
            let rows = stmt.query_map(params_from_iter(chunk.iter()), |r| {
                Ok((r.get::<_, String>(0)?, r.get::<_, i64>(1)?))
            })?;
            for row in rows {
                let (id, n) = row?;
                *hits.entry(id).or_insert(0) += n;
            }
        }
        let mut entries: Vec<(String, i64)> = hits.into_iter().collect();
        entries.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| cmp_utf16(&a.0, &b.0)));
        Ok(entries
            .into_iter()
            .take(limit)
            .map(|(id, _)| MemoryNodeId::new(id))
            .collect())
    }

    /// The clerk-made memories holding any of `terms` among their indexed words, or one of `ids`, in the
    /// order the bank wrote them (their rowid).
    pub fn related_candidates(
        &self,
        terms: &[String],
        ids: &[MemoryNodeId],
    ) -> Result<Vec<MemoryNode>> {
        let conn = self.lock();
        let mut by_place: BTreeMap<i64, MemoryNode> = BTreeMap::new();
        for chunk in distinct(terms).chunks(ID_CHUNK) {
            let sql = format!(
                "SELECT memory_node.rowid, memory_node.body FROM memory_node WHERE memory_node.id IN (SELECT node_id FROM memory_term WHERE term IN ({}))",
                placeholders(chunk.len())
            );
            let mut stmt = conn.prepare(&sql)?;
            let rows = stmt.query_map(params_from_iter(chunk.iter()), |r| {
                Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?))
            })?;
            for row in rows {
                let (place, body) = row?;
                by_place.insert(place, decode::<MemoryNode>(&body)?);
            }
        }
        let keys: Vec<String> = ids.iter().map(|i| i.value.clone()).collect();
        for chunk in distinct(&keys).chunks(ID_CHUNK) {
            let sql = format!("SELECT memory_node.rowid, memory_node.body FROM memory_node WHERE memory_node.id IN ({})", placeholders(chunk.len()));
            let mut stmt = conn.prepare(&sql)?;
            let rows = stmt.query_map(params_from_iter(chunk.iter()), |r| {
                Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?))
            })?;
            for row in rows {
                let (place, body) = row?;
                by_place.insert(place, decode::<MemoryNode>(&body)?);
            }
        }
        Ok(by_place
            .into_values()
            .filter(|n| n.kind.is_clerk_memory())
            .collect())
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
            placeholders(kinds.len())
        );
        let mut stmt = conn.prepare(&sql)?;
        let mut args: Vec<String> = vec![episode.value.clone()];
        args.extend(kinds.iter().map(|k| k.name().to_string()));
        let rows = stmt.query_map(params_from_iter(args.iter()), |r| r.get::<_, String>(0))?;
        rows.map(|r| decode::<MemoryNode>(&r?)).collect()
    }

    /// Every link of this relation with a weight of at least `min_weight`, oldest first.
    pub fn edges_of_relation(
        &self,
        relation: MemoryRelationKind,
        min_weight: f32,
    ) -> Result<Vec<MemoryEdge>> {
        let all: Vec<MemoryEdge> = Self::bodies(
            &self.lock(),
            "SELECT body FROM memory_edge WHERE relation = ? ORDER BY rowid",
            &[&relation.name()],
        )?;
        Ok(all.into_iter().filter(|e| e.weight >= min_weight).collect())
    }

    /// The links of this relation that start or end at any of `ids`, each once, in no particular order.
    pub fn edges_of_relation_touching(
        &self,
        relation: MemoryRelationKind,
        ids: &[MemoryNodeId],
    ) -> Result<Vec<MemoryEdge>> {
        let conn = self.lock();
        let keys: Vec<String> = ids.iter().map(|i| i.value.clone()).collect();
        let mut seen = HashSet::new();
        let mut out = Vec::new();
        for chunk in distinct(&keys).chunks(ID_CHUNK) {
            let marks = placeholders(chunk.len());
            let sql = format!("SELECT body FROM memory_edge WHERE relation = ? AND (from_id IN ({marks}) OR to_id IN ({marks}))");
            let mut stmt = conn.prepare(&sql)?;
            let mut args: Vec<&str> = vec![relation.name()];
            args.extend(chunk.iter().map(String::as_str));
            args.extend(chunk.iter().map(String::as_str));
            let rows = stmt.query_map(params_from_iter(args.iter()), |r| r.get::<_, String>(0))?;
            for row in rows {
                let edge: MemoryEdge = decode(&row?)?;
                if seen.insert(edge.id.clone()) {
                    out.push(edge);
                }
            }
        }
        Ok(out)
    }

    /// Of these memories, the ones a `Supersedes` link in this bank replaces.
    pub fn superseded_among(&self, ids: &[MemoryNodeId]) -> Result<HashSet<MemoryNodeId>> {
        let conn = self.lock();
        let keys: Vec<String> = ids.iter().map(|i| i.value.clone()).collect();
        let mut out = HashSet::new();
        for chunk in distinct(&keys).chunks(ID_CHUNK) {
            let sql = format!("SELECT DISTINCT to_id FROM memory_edge WHERE relation = 'Supersedes' AND to_id IN ({})", placeholders(chunk.len()));
            let mut stmt = conn.prepare(&sql)?;
            let rows = stmt.query_map(params_from_iter(chunk.iter()), |r| r.get::<_, String>(0))?;
            for row in rows {
                out.insert(MemoryNodeId::new(row?));
            }
        }
        Ok(out)
    }

    /// How many clerk-made memories the bank holds.
    pub fn memory_count(&self) -> Result<usize> {
        let n: i64 = self.lock().query_row(
            &format!("SELECT COUNT(*) FROM memory_node WHERE kind IN {CLERK_KINDS}"),
            [],
            |r| r.get(0),
        )?;
        Ok(n as usize)
    }

    /// How many clerk-made memories hold `term`.
    pub fn term_memory_count(&self, term: &str) -> Result<usize> {
        let n: i64 = self.lock().query_row(
            "SELECT COUNT(*) FROM memory_term WHERE term = ?",
            [term],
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
            &self.lock(),
            &format!("SELECT body FROM memory_node WHERE +kind IN {CLERK_KINDS} ORDER BY created_at DESC, id LIMIT ?1 OFFSET ?2"),
            &[&(limit as i64), &(offset as i64)],
        )
    }

    /// Up to `limit` clerk-made memories with no saved vector in `space`.
    pub fn clerk_nodes_without_vectors(
        &self,
        space: &str,
        limit: usize,
    ) -> Result<Vec<MemoryNode>> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        Self::bodies(
            &self.lock(),
            &format!(
                "SELECT body FROM memory_node WHERE kind IN {CLERK_KINDS} AND NOT EXISTS \
                 (SELECT 1 FROM memory_vector WHERE memory_vector.node_id = memory_node.id AND memory_vector.space = ?1) LIMIT ?2"
            ),
            &[&space, &(limit as i64)],
        )
    }

    /// The episodes made by this source session.
    pub fn episodes_by_source(&self, source_session_id: &str) -> Result<Vec<MemoryEpisode>> {
        Self::bodies(
            &self.lock(),
            "SELECT body FROM memory_episode WHERE source_session_id = ? ORDER BY rowid",
            &[&source_session_id],
        )
    }

    /// The episodes with these ids, unknown ids skipped.
    pub fn episodes_by_ids(&self, ids: &[MemoryEpisodeId]) -> Result<Vec<MemoryEpisode>> {
        let keys: Vec<String> = ids.iter().map(|i| i.value.clone()).collect();
        Self::bodies_in(
            &self.lock(),
            "SELECT body FROM memory_episode WHERE id IN",
            &keys,
            "",
        )
    }

    /// The sections with these ids, unknown ids skipped.
    pub fn sections_by_ids(&self, ids: &[MemorySectionId]) -> Result<Vec<MemorySection>> {
        let keys: Vec<String> = ids.iter().map(|i| i.value.clone()).collect();
        Self::bodies_in(
            &self.lock(),
            "SELECT body FROM memory_section WHERE id IN",
            &keys,
            "",
        )
    }

    /// The queue entries in this status, oldest (lowest sequence) first.
    pub fn queue_entries(&self, status: MemoryQueueStatus) -> Result<Vec<MemoryQueueEntry>> {
        Self::bodies(
            &self.lock(),
            "SELECT body FROM memory_queue WHERE status = ? ORDER BY sequence",
            &[&status.name()],
        )
    }

    /// The id of the first memory written.
    pub fn first_node_id(&self) -> Result<Option<MemoryNodeId>> {
        Ok(self
            .lock()
            .query_row(
                "SELECT id FROM memory_node ORDER BY rowid LIMIT 1",
                [],
                |r| r.get::<_, String>(0),
            )
            .optional()?
            .map(MemoryNodeId::new))
    }

    /// Every episode id, in insertion order.
    pub fn episode_ids(&self) -> Result<Vec<MemoryEpisodeId>> {
        Ok(Self::strings(
            &self.lock(),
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
        if counted > 0
            && Self::id_at_rowid(&conn, "memory_episode", counted as i64)?.as_deref()
                != last.map(|l| l.value.as_str())
        {
            return Ok(None);
        }
        Ok(Some(
            Self::strings(
                &conn,
                "SELECT id FROM memory_episode WHERE rowid > ? ORDER BY rowid",
                &[&(counted as i64)],
            )?
            .into_iter()
            .map(MemoryEpisodeId::new)
            .collect(),
        ))
    }

    // ---- vectors ------------------------------------------------------------------------------------------

    /// Every saved vector of `space`, a page at a time, in node-id order. A blob that cannot be decoded is a cache miss.
    pub fn load_vectors(
        &self,
        space: &str,
        mut action: impl FnMut(&str, i32, Vec<f32>),
    ) -> Result<()> {
        let conn = self.lock();
        let mut after = String::new();
        loop {
            let mut stmt = conn.prepare_cached("SELECT node_id, text_hash, bytes FROM memory_vector WHERE space = ?1 AND node_id > ?2 ORDER BY node_id LIMIT ?3")?;
            let rows: Vec<(String, i64, Vec<u8>)> = stmt
                .query_map(params![space, after, VECTOR_PAGE as i64], |r| {
                    Ok((r.get(0)?, r.get(1)?, r.get(2)?))
                })?
                .collect::<std::result::Result<_, _>>()?;
            for (id, hash, bytes) in &rows {
                if let Ok(v) = decode_vector(bytes) {
                    action(id, *hash as i32, v);
                }
            }
            if rows.len() < VECTOR_PAGE {
                return Ok(());
            }
            after = rows.last().map(|r| r.0.clone()).unwrap_or_default();
        }
    }

    /// One page of the saved vectors of `space`: those after memory `after` (empty for the first page), at most `limit`, in memory-id order.
    /// A blob that cannot be decoded is a cache miss and is left out. The second answer is the cursor for the next page: the last row's id
    /// (decoded or not) when the page was full, `None` when it was the last.
    pub fn vectors_page(
        &self,
        space: &str,
        after: &str,
        limit: usize,
    ) -> Result<(Vec<StoredVector>, Option<String>)> {
        let conn = self.lock();
        let mut stmt = conn.prepare_cached("SELECT node_id, text_hash, bytes FROM memory_vector WHERE space = ?1 AND node_id > ?2 ORDER BY node_id LIMIT ?3")?;
        let rows: Vec<(String, i64, Vec<u8>)> = stmt
            .query_map(params![space, after, limit as i64], |r| {
                Ok((r.get(0)?, r.get(1)?, r.get(2)?))
            })?
            .collect::<std::result::Result<_, _>>()?;
        let next = (limit > 0 && rows.len() == limit)
            .then(|| rows.last().map(|r| r.0.clone()))
            .flatten();
        let vectors = rows
            .into_iter()
            .filter_map(|(id, hash, bytes)| {
                decode_vector(&bytes).ok().map(|vector| StoredVector {
                    node_id: id,
                    text_hash: hash as i32,
                    vector,
                })
            })
            .collect();
        Ok((vectors, next))
    }

    /// The saved vectors of these memories in `space`, with the hash of the text each was made from.
    pub fn fetch_vectors(
        &self,
        space: &str,
        node_ids: &[String],
    ) -> Result<HashMap<String, StoredVector>> {
        let conn = self.lock();
        let mut found = HashMap::new();
        for chunk in distinct(node_ids).chunks(ID_CHUNK) {
            let sql = format!("SELECT node_id, text_hash, bytes FROM memory_vector WHERE space = ? AND node_id IN ({})", placeholders(chunk.len()));
            let mut stmt = conn.prepare(&sql)?;
            let mut args: Vec<&str> = vec![space];
            args.extend(chunk.iter().map(String::as_str));
            let rows = stmt.query_map(params_from_iter(args.iter()), |r| {
                Ok((
                    r.get::<_, String>(0)?,
                    r.get::<_, i64>(1)?,
                    r.get::<_, Vec<u8>>(2)?,
                ))
            })?;
            for row in rows {
                let (id, hash, bytes) = row?;
                if let Ok(vector) = decode_vector(&bytes) {
                    found.insert(
                        id.clone(),
                        StoredVector {
                            node_id: id,
                            text_hash: hash as i32,
                            vector,
                        },
                    );
                }
            }
        }
        Ok(found)
    }

    /// Saves (or replaces) vectors in `space`, float32 encoded, in one transaction.
    pub fn save_vectors(&self, space: &str, vectors: &[StoredVector]) -> Result<()> {
        if vectors.is_empty() {
            return Ok(());
        }
        let conn = self.lock();
        let tx = conn.unchecked_transaction()?;
        for v in vectors {
            tx.execute(
                "INSERT OR REPLACE INTO memory_vector(node_id, space, text_hash, bytes) VALUES (?, ?, ?, ?)",
                params![v.node_id, space, v.text_hash as i64, encode_vector(&v.vector)],
            )?;
        }
        tx.commit()?;
        Ok(())
    }

    // ---- commit -------------------------------------------------------------------------------------------

    /// Applies `mutation` when the bank is at `expected_revision`: `Ok(false)` when it is not (stale),
    /// an error naming the first rule broken when the mutation is invalid (nothing is written).
    /// The bank is not loaded: the revision and the rows the mutation names are read by key.
    pub fn commit(&self, expected_revision: i64, mutation: &MemoryStoreMutation) -> Result<bool> {
        let conn = self.lock();
        let revision = Self::revision_of(&conn)?;
        if revision != expected_revision {
            return Ok(false);
        }
        let slice = self.validate(&conn, mutation, revision)?;
        if let Some(guard) = &self.guard {
            guard(&slice, mutation)?;
        }
        let tx = conn.unchecked_transaction()?;
        write_mutation(&tx, mutation)?;
        tx.execute(
            "INSERT OR REPLACE INTO memory_meta(key, value) VALUES ('revision', ?)",
            [(revision + 1).to_string()],
        )?;
        tx.commit()?;
        Ok(true)
    }

    fn existing(conn: &Connection, table: &str, keys: &[String]) -> Result<HashSet<String>> {
        let mut out = HashSet::new();
        for chunk in distinct(keys).chunks(ID_CHUNK) {
            let sql = format!(
                "SELECT id FROM {table} WHERE id IN ({})",
                placeholders(chunk.len())
            );
            let mut stmt = conn.prepare(&sql)?;
            let rows = stmt.query_map(params_from_iter(chunk.iter()), |r| r.get::<_, String>(0))?;
            for row in rows {
                out.insert(row?);
            }
        }
        Ok(out)
    }

    /// `applyMutation`'s checks against the rows the mutation names. Returns the slice (the queue entries it
    /// collides with, the memories its `Supersedes` links point at and the links touching them).
    fn validate(
        &self,
        conn: &Connection,
        m: &MemoryStoreMutation,
        revision: i64,
    ) -> Result<MemorySnapshot> {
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
            .collect();
        let edge_keys: Vec<String> = m.edges_to_add.iter().map(|e| e.id.value.clone()).collect();
        let episodes = Self::existing(conn, "memory_episode", &episode_keys)?;
        let sections = Self::existing(conn, "memory_section", &section_keys)?;
        let nodes = Self::existing(conn, "memory_node", &node_keys)?;
        let edges = Self::existing(conn, "memory_edge", &edge_keys)?;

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
        let mut new_edges = HashSet::new();
        for e in &m.edges_to_add {
            if edges.contains(&e.id.value) || !new_edges.insert(e.id.value.clone()) {
                return invalid(format!("Memory edge {} already exists", e.id.value));
            }
            let known = |id: &str| nodes.contains(id) || new_nodes.contains(id);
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
            conn,
            "SELECT body FROM memory_queue WHERE id IN",
            &queue_ids,
            "",
        )?;
        let sequences: Vec<i64> = m.queue_upserts.iter().map(|q| q.sequence).collect();
        for chunk in sequences.chunks(ID_CHUNK) {
            let sql = format!(
                "SELECT body FROM memory_queue WHERE sequence IN ({})",
                placeholders(chunk.len())
            );
            let mut stmt = conn.prepare(&sql)?;
            let rows = stmt.query_map(params_from_iter(chunk.iter()), |r| r.get::<_, String>(0))?;
            for row in rows {
                let entry: MemoryQueueEntry = decode(&row?)?;
                if !slice_queue.iter().any(|q| q.id == entry.id) {
                    slice_queue.push(entry);
                }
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

        // For rewrites: the superseded memories with the links that give them their weight.
        let superseded: Vec<String> = m
            .edges_to_add
            .iter()
            .filter(|e| e.relation == MemoryRelationKind::Supersedes)
            .map(|e| e.to.value.clone())
            .collect();
        let slice_nodes: Vec<MemoryNode> = Self::bodies_in(
            conn,
            "SELECT body FROM memory_node WHERE id IN",
            &superseded,
            "",
        )?;
        let mut slice_edges: Vec<MemoryEdge> = Vec::new();
        let mut seen_edges = HashSet::new();
        for node in &slice_nodes {
            let touching: Vec<MemoryEdge> = Self::bodies(
                conn,
                "SELECT body FROM memory_edge WHERE from_id = ?1 OR to_id = ?1 ORDER BY rowid LIMIT ?2",
                &[&node.id.value, &(i32::MAX as i64)],
            )?;
            for e in touching {
                if seen_edges.insert(e.id.clone()) {
                    slice_edges.push(e);
                }
            }
        }
        Ok(MemorySnapshot {
            revision,
            nodes: slice_nodes.into_iter().map(Arc::new).collect(),
            edges: slice_edges.into_iter().map(Arc::new).collect(),
            queue: slice_queue,
            ..MemorySnapshot::default()
        })
    }
}

fn distinct(keys: &[String]) -> Vec<String> {
    let mut seen = BTreeSet::new();
    keys.iter()
        .filter(|k| seen.insert((*k).clone()))
        .cloned()
        .collect()
}

fn write_mutation(tx: &rusqlite::Transaction<'_>, m: &MemoryStoreMutation) -> Result<()> {
    for e in &m.episodes_to_add {
        tx.execute(
            "INSERT INTO memory_episode(id, project_id, created_at, body, source_session_id) VALUES (?, ?, ?, ?, ?)",
            params![e.id.value, e.project_id, e.created_at_epoch_millis, encode(e)?, e.source_session_id],
        )?;
    }
    for s in &m.sections_to_add {
        tx.execute(
            "INSERT INTO memory_section(id, episode_id, body) VALUES (?, ?, ?)",
            params![s.id.value, s.episode_id.value, encode(s)?],
        )?;
    }
    for n in m.nodes_to_add.iter().filter(|n| n.kind.is_clerk_memory()) {
        for term in memory_index_terms(n) {
            tx.execute(
                "INSERT OR IGNORE INTO memory_term(term, node_id) VALUES (?, ?)",
                params![term, n.id.value],
            )?;
        }
    }
    for n in &m.nodes_to_add {
        for ep in &n.source_episode_ids {
            tx.execute(
                "INSERT OR IGNORE INTO memory_node_episode(episode_id, node_id) VALUES (?, ?)",
                params![ep.value, n.id.value],
            )?;
        }
    }
    for n in &m.nodes_to_add {
        tx.execute(
            "INSERT INTO memory_node(id, kind, text, created_at, body) VALUES (?, ?, ?, ?, ?)",
            params![
                n.id.value,
                n.kind.name(),
                n.text,
                n.created_at_epoch_millis,
                encode(n)?
            ],
        )?;
    }
    for e in &m.edges_to_add {
        tx.execute(
            "INSERT INTO memory_edge(id, from_id, to_id, relation, body) VALUES (?, ?, ?, ?, ?)",
            params![
                e.id.value,
                e.from.value,
                e.to.value,
                e.relation.name(),
                encode(e)?
            ],
        )?;
    }
    for q in &m.queue_upserts {
        tx.execute(
            "INSERT OR REPLACE INTO memory_queue(id, sequence, episode_id, stage, status, body) VALUES (?, ?, ?, ?, ?, ?)",
            params![q.id.value, q.sequence, q.episode_id.value, q.stage.name(), q.status.name(), encode(q)?],
        )?;
    }
    for key in &m.condensation_declines_to_add {
        tx.execute(
            "INSERT OR IGNORE INTO memory_declined_condensation(cluster_key) VALUES (?)",
            [key],
        )?;
    }
    Ok(())
}

/// `text_hash` for a memory's text, as recall's vector cache stores it.
pub fn text_hash(text: &str) -> i32 {
    java_string_hash(text)
}
