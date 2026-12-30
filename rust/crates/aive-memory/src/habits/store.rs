//! The procedure store (Kotlin reads it through `ProcedureStore.kt`): a workflow-owned,
//! add-only catalogue of receipts, procedure definitions, evidence and sidecar artifacts, in SQLite with the
//! schema Kotlin's SQLDelight file defines. Every mutation validates the same invariants inside one
//! transaction; the revision is read from SQLite on every operation, never cached; a stored row that is
//! invalid, foreign or dangling makes the bank unreadable instead of being silently filtered.
//!
//! Every run counts, and the runs of one action fold into one record with their counts ([`super::fold`]) as receipts are
//! written: a bank holds its newest runs whole and the rest folded. Reads are keyed: [`SqlProcedureStore::trace_operations`]
//! counts records per operation from the index and [`SqlProcedureStore::traces_for`] reads one operation's
//! records, so habits form one operation at a time ([`HabitReach::formed_habits`]) and equal forming from every receipt.

use super::action::{fingerprint, MAX_SOURCE_BYTES};
use super::fold;
use super::formation::{self, FormedHabit, HabitSettings};
use super::hit;
use super::invalid::Invalid;
use super::log::{self, HabitLogEntry};
use super::replay::sha256_hex;
use super::sequences;
use super::trace::{
    ProcedureTrace, ProcedureTraceOutcome, ProcedureTracePhase, ProcedureTraceVerification,
};
use crate::bank::former;
use crate::text::{char_count, is_blank};
use rusqlite::{params, Connection, OptionalExtension, ToSql, Transaction, TransactionBehavior};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashSet};

/// The schema. `procedure_fold` holds the folded runs, and `procedure_folded` the marks (64 bits of a key's digest) of the
/// receipts folded into them that could be reported again.
pub const SCHEMA: &str = "
CREATE TABLE IF NOT EXISTS procedure_meta (
  key TEXT NOT NULL PRIMARY KEY,
  value TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS procedure_definition (
  ref TEXT NOT NULL PRIMARY KEY,
  body TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS procedure_evidence (
  id TEXT NOT NULL PRIMARY KEY,
  procedure_ref TEXT NOT NULL,
  receipt_id TEXT NOT NULL,
  body TEXT NOT NULL,
  UNIQUE(procedure_ref, receipt_id)
);
CREATE TABLE IF NOT EXISTS procedure_trace (
  receipt_key TEXT NOT NULL PRIMARY KEY,
  body TEXT NOT NULL,
  operation TEXT
);
CREATE INDEX IF NOT EXISTS procedure_trace_operation ON procedure_trace(operation);
CREATE TABLE IF NOT EXISTS procedure_fold (
  receipt_key TEXT NOT NULL PRIMARY KEY,
  body TEXT NOT NULL,
  operation TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS procedure_fold_operation ON procedure_fold(operation);
CREATE TABLE IF NOT EXISTS procedure_folded (receipt INTEGER PRIMARY KEY);
CREATE TABLE IF NOT EXISTS procedure_artifact (
  digest TEXT NOT NULL PRIMARY KEY,
  body TEXT NOT NULL
);
";

/// The version in `PRAGMA user_version`: 1 ends the key of what was said of a habit in [`crate::bank::codec::stable_hash`]. 0, with the same
/// tables, ended it in a hash over UTF-16 units ([`former`]).
pub const SCHEMA_VERSION: i64 = 1;

/// Workflow identity is part of the address; names alone cannot identify trusted code.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ProcedureReference {
    pub workflow_id: String,
    pub name: String,
    pub version: u32,
}

impl ProcedureReference {
    pub fn validate(&self) -> Result<(), Invalid> {
        if is_blank(&self.workflow_id) || char_count(&self.workflow_id) > 256 {
            return Err(Invalid::Value("Invalid procedure workflow"));
        }
        if !hit(full!("[a-z][a-z0-9.-]{0,127}"), &self.name) {
            return Err(Invalid::Value("Invalid procedure name"));
        }
        if self.version == 0 {
            return Err(Invalid::Value("A procedure version is positive"));
        }
        Ok(())
    }

    fn key(&self) -> String {
        format!("{}@{}", self.name, self.version)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ProcedureKind {
    Reflex,
    Habit,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ProcedureSideEffect {
    ReadOnly,
    Reversible,
    Mutating,
    Privileged,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ProcedureParameter {
    pub name: String,
    #[serde(rename = "type")]
    pub kind: super::trace::ProcedureParameterType,
    #[serde(default = "yes")]
    pub required: bool,
    #[serde(default = "default_max_length")]
    pub max_length: u32,
}

fn yes() -> bool {
    true
}

fn default_max_length() -> u32 {
    256
}

/// A step describes an existing executor operation; no script body, shell interpolation, or arbitrary
/// remotely supplied command is accepted. `depends_on` must reference earlier steps.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ProcedureStep {
    pub id: String,
    pub executor_kind: String,
    pub operation_id: String,
    pub side_effect: ProcedureSideEffect,
    #[serde(default)]
    pub parameter_bindings: BTreeMap<String, String>,
    #[serde(default)]
    pub depends_on: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ProcedureDefinition {
    #[serde(rename = "ref")]
    pub reference: ProcedureReference,
    pub kind: ProcedureKind,
    pub summary: String,
    pub content_digest: String,
    pub source_episode_ids: Vec<EpisodeId>,
    pub parameters: Vec<ProcedureParameter>,
    pub steps: Vec<ProcedureStep>,
    #[serde(default)]
    pub preconditions: Vec<String>,
    #[serde(default)]
    pub verification_checks: Vec<String>,
    pub created_at_epoch_millis: i64,
}

/// `MemoryEpisodeId`: serialised as `{"value": "..."}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct EpisodeId {
    pub value: String,
}

impl ProcedureDefinition {
    pub fn validate(&self) -> Result<(), Invalid> {
        self.reference.validate()?;
        if is_blank(&self.summary) || char_count(&self.summary) > 240 {
            return Err(Invalid::Value("A summary is 1..240 characters"));
        }
        if !hit(full!("sha256:[0-9a-f]{64}"), &self.content_digest) {
            return Err(Invalid::Value("Procedure digest must be SHA-256"));
        }
        if self.source_episode_ids.is_empty()
            || self.source_episode_ids.len() > 128
            || self.source_episode_ids.iter().any(|e| is_blank(&e.value))
        {
            return Err(Invalid::Value("A procedure names 1..128 source episodes"));
        }
        let names: HashSet<&str> = self.parameters.iter().map(|p| p.name.as_str()).collect();
        if self.parameters.len() > 32 || names.len() != self.parameters.len() {
            return Err(Invalid::Value("Parameters must be unique and bounded"));
        }
        for p in &self.parameters {
            if !hit(full!("[A-Za-z][A-Za-z0-9_]{0,63}"), &p.name) {
                return Err(Invalid::Value("Invalid parameter name"));
            }
            if !(1..=4096).contains(&p.max_length) {
                return Err(Invalid::Value("Parameter bound must be 1..4096"));
            }
        }
        if !(1..=32).contains(&self.steps.len()) {
            return Err(Invalid::Value("A procedure has 1..32 steps"));
        }
        if self.kind == ProcedureKind::Reflex && self.steps.len() != 1 {
            return Err(Invalid::Value("A reflex is one step"));
        }
        if self.kind == ProcedureKind::Habit && self.steps.len() < 2 {
            return Err(Invalid::Value("A habit is two or more steps"));
        }
        let mut earlier: HashSet<&str> = HashSet::new();
        for step in &self.steps {
            if !hit(full!("[A-Za-z][A-Za-z0-9_-]{0,63}"), &step.id) {
                return Err(Invalid::Value("Invalid step id"));
            }
            if earlier.contains(step.id.as_str()) {
                return Err(Invalid::Value("Step ids are unique"));
            }
            if is_blank(&step.executor_kind)
                || char_count(&step.executor_kind) > 64
                || is_blank(&step.operation_id)
                || char_count(&step.operation_id) > 128
            {
                return Err(Invalid::Value("Invalid step executor or operation"));
            }
            if step.parameter_bindings.len() > 32
                || step.parameter_bindings.iter().any(|(k, v)| {
                    !hit(full!("[A-Za-z][A-Za-z0-9_]{0,63}"), k) || char_count(v) > 256
                })
                || step.depends_on.len() > 32
            {
                return Err(Invalid::Value("Invalid step bindings"));
            }
            if !step.depends_on.iter().all(|d| earlier.contains(d.as_str())) {
                return Err(Invalid::Value("Dependencies must refer to earlier steps"));
            }
            earlier.insert(step.id.as_str());
        }
        if self.preconditions.len() > 32
            || self.verification_checks.len() > 32
            || self
                .preconditions
                .iter()
                .chain(&self.verification_checks)
                .any(|t| is_blank(t) || char_count(t) > 256)
        {
            return Err(Invalid::Value("Invalid preconditions or checks"));
        }
        Ok(())
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ProcedureEvidenceOutcome {
    Unknown,
    Failed,
    Completed,
    Verified,
}

/// An attributed report, not an authorization or proof of correctness.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ProcedureEvidence {
    pub id: String,
    pub procedure: ProcedureReference,
    pub source_episode_id: EpisodeId,
    pub task_run_id: String,
    pub receipt_id: String,
    pub outcome: ProcedureEvidenceOutcome,
    pub recorded_at_epoch_millis: i64,
}

impl ProcedureEvidence {
    pub fn validate(&self) -> Result<(), Invalid> {
        if is_blank(&self.id) || char_count(&self.id) > 128 {
            return Err(Invalid::Value("Invalid evidence id"));
        }
        self.procedure.validate()?;
        if is_blank(&self.source_episode_id.value) {
            return Err(Invalid::Value("Evidence names its source episode"));
        }
        if is_blank(&self.task_run_id)
            || char_count(&self.task_run_id) > 256
            || is_blank(&self.receipt_id)
            || char_count(&self.receipt_id) > 256
        {
            return Err(Invalid::Value("Invalid evidence receipt"));
        }
        Ok(())
    }
}

/// An explicitly supplied UTF-8 procedure source, kept in its producing workflow's sidecar, addressed by
/// its content. Neither storing nor exporting the source authorizes it to run.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ProcedureArtifact {
    pub workflow_id: String,
    pub digest: String,
    pub source: String,
}

impl ProcedureArtifact {
    pub fn from_source(workflow_id: &str, source: &str) -> Result<Self, Invalid> {
        let digest = fingerprint(source).ok_or(Invalid::Value("A source is at most 64 KiB"))?;
        let a = Self {
            workflow_id: workflow_id.into(),
            digest,
            source: source.into(),
        };
        a.validate()?;
        Ok(a)
    }

    pub fn validate(&self) -> Result<(), Invalid> {
        if is_blank(&self.workflow_id) || char_count(&self.workflow_id) > 256 {
            return Err(Invalid::Value("Invalid artifact workflow"));
        }
        if !hit(full!("sha256:[0-9a-f]{64}"), &self.digest) {
            return Err(Invalid::Value("Invalid artifact digest"));
        }
        if self.source.is_empty()
            || self.source.contains('\0')
            || self.source.len() > MAX_SOURCE_BYTES
        {
            return Err(Invalid::Value("Invalid procedure source"));
        }
        Ok(())
    }

    /// Always recompute; a caller-supplied digest is not proof of content integrity.
    pub fn verify(&self) -> Result<(), Invalid> {
        if fingerprint(&self.source).as_deref() == Some(self.digest.as_str()) {
            Ok(())
        } else {
            Err(Invalid::Tampered)
        }
    }
}

/// What a bank holds: the catalogue, its evidence, its receipts and its sidecar sources.
#[derive(Debug, Clone, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ProcedureSnapshot {
    #[serde(default)]
    pub revision: i64,
    #[serde(default)]
    pub definitions: Vec<ProcedureDefinition>,
    #[serde(default)]
    pub evidence: Vec<ProcedureEvidence>,
    /// The execution receipts, source-redacted, independent of summarized contextual memory; the runs of one action folded
    /// into one ([`super::fold`]) when they come from a [`SqlProcedureStore`].
    #[serde(default)]
    pub traces: Vec<ProcedureTrace>,
    #[serde(default)]
    pub artifacts: Vec<ProcedureArtifact>,
}

#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct ProcedureMutation {
    pub definitions_to_add: Vec<ProcedureDefinition>,
    pub evidence_to_add: Vec<ProcedureEvidence>,
    pub traces_to_add: Vec<ProcedureTrace>,
    pub artifacts_to_add: Vec<ProcedureArtifact>,
}

impl ProcedureMutation {
    fn is_empty(&self) -> bool {
        self.definitions_to_add.is_empty()
            && self.evidence_to_add.is_empty()
            && self.traces_to_add.is_empty()
            && self.artifacts_to_add.is_empty()
    }
}

fn all_unique<T: std::hash::Hash + Eq>(items: impl Iterator<Item = T>) -> bool {
    let mut seen = HashSet::new();
    items.into_iter().all(|i| seen.insert(i))
}

/// Checks a whole snapshot against the invariants of a bank: nothing foreign, duplicated or dangling.
pub fn validate_snapshot(workflow_id: &str, s: &ProcedureSnapshot) -> Result<(), Invalid> {
    validate_records(workflow_id, s)?;
    let refs: HashSet<&ProcedureReference> = s.definitions.iter().map(|d| &d.reference).collect();
    if !s.evidence.iter().all(|e| refs.contains(&e.procedure)) {
        return Err(DANGLING);
    }
    Ok(())
}

const EMPTY: Invalid = Invalid::Value("Empty procedural memory mutation");
const DANGLING: Invalid =
    Invalid::Missing("Evidence must reference an existing procedure in this bank");
const VERSION_HELD: Invalid =
    Invalid::Duplicate("A procedure version is immutable and may be inserted only once");
const EVIDENCE_HELD: Invalid = Invalid::Duplicate("Duplicate procedural evidence id");
const USE_HELD: Invalid =
    Invalid::Duplicate("An execution receipt may be recorded only once per procedure");
const RECEIPT_HELD: Invalid =
    Invalid::Duplicate("An execution receipt can be stored only once per workflow and attempt");
const SOURCE_HELD: Invalid = Invalid::Duplicate("Duplicate procedure artifact digest");

/// The invariants records keep among themselves; what evidence refers to is checked where it can be looked up.
fn validate_records(workflow_id: &str, s: &ProcedureSnapshot) -> Result<(), Invalid> {
    if s.revision < 0 {
        return Err(Invalid::Value("A revision is not negative"));
    }
    for d in &s.definitions {
        d.validate()?;
    }
    for e in &s.evidence {
        e.validate()?;
    }
    for t in &s.traces {
        t.validate()?;
    }
    for a in &s.artifacts {
        a.validate()?;
    }
    if !s
        .definitions
        .iter()
        .all(|d| d.reference.workflow_id == workflow_id)
    {
        return Err(Invalid::Foreign(
            "Cannot write a procedure belonging to another workflow bank",
        ));
    }
    if !all_unique(s.definitions.iter().map(|d| d.reference.clone())) {
        return Err(VERSION_HELD);
    }
    if !s
        .evidence
        .iter()
        .all(|e| e.procedure.workflow_id == workflow_id)
    {
        return Err(Invalid::Foreign(
            "Cannot bank evidence for another workflow",
        ));
    }
    if !all_unique(s.evidence.iter().map(|e| e.id.clone())) {
        return Err(EVIDENCE_HELD);
    }
    if !all_unique(
        s.evidence
            .iter()
            .map(|e| (e.procedure.clone(), e.receipt_id.clone())),
    ) {
        return Err(USE_HELD);
    }
    if !s.traces.iter().all(|t| t.workflow_id == workflow_id) {
        return Err(Invalid::Foreign("Cannot bank a trace for another workflow"));
    }
    if !all_unique(s.traces.iter().map(ProcedureTrace::receipt_key)) {
        return Err(RECEIPT_HELD);
    }
    if !s.artifacts.iter().all(|a| a.workflow_id == workflow_id) {
        return Err(Invalid::Foreign(
            "Cannot store another workflow's procedure artifact",
        ));
    }
    if !all_unique(s.artifacts.iter().map(|a| a.digest.clone())) {
        return Err(SOURCE_HELD);
    }
    Ok(())
}

/// The snapshot after `mutation`, or none on a revision conflict; an invalid or cross-bank write is an error.
pub fn apply(
    workflow_id: &str,
    current: &ProcedureSnapshot,
    expected_revision: i64,
    mutation: &ProcedureMutation,
) -> Result<Option<ProcedureSnapshot>, Invalid> {
    if current.revision != expected_revision {
        return Ok(None);
    }
    if mutation.is_empty() {
        return Err(EMPTY);
    }
    let next = ProcedureSnapshot {
        revision: current.revision + 1,
        definitions: [
            current.definitions.clone(),
            mutation.definitions_to_add.clone(),
        ]
        .concat(),
        evidence: [current.evidence.clone(), mutation.evidence_to_add.clone()].concat(),
        traces: [current.traces.clone(), mutation.traces_to_add.clone()].concat(),
        artifacts: [current.artifacts.clone(), mutation.artifacts_to_add.clone()].concat(),
    };
    validate_snapshot(workflow_id, &next)?;
    for a in &mutation.artifacts_to_add {
        a.verify()?;
    }
    Ok(Some(next))
}

fn bank_key(workflow_id: &str) -> Result<(), Invalid> {
    if is_blank(workflow_id) {
        Err(Invalid::Value("A procedure bank requires a workflow id"))
    } else {
        Ok(())
    }
}

/// Per-workflow test/preview store, with exactly the same invariants as [`SqlProcedureStore`]. No
/// persistence is claimed, and receipts stay whole: nothing is folded.
#[derive(Debug)]
pub struct InMemoryProcedureStore {
    pub workflow_id: String,
    snapshot: ProcedureSnapshot,
}

impl InMemoryProcedureStore {
    pub fn new(workflow_id: &str, initial: ProcedureSnapshot) -> Result<Self, Invalid> {
        bank_key(workflow_id)?;
        validate_snapshot(workflow_id, &initial)?;
        Ok(Self {
            workflow_id: workflow_id.into(),
            snapshot: initial,
        })
    }

    pub fn read(&self) -> ProcedureSnapshot {
        self.snapshot.clone()
    }

    pub fn commit(
        &mut self,
        expected_revision: i64,
        mutation: &ProcedureMutation,
    ) -> Result<bool, Invalid> {
        match apply(
            &self.workflow_id,
            &self.snapshot,
            expected_revision,
            mutation,
        )? {
            Some(next) => {
                self.snapshot = next;
                Ok(true)
            }
            None => Ok(false),
        }
    }
}

/// A stored value could not be read back: the bank is unreadable rather than partly trusted.
#[derive(Debug)]
pub struct StoreCorruption(pub String);

impl std::fmt::Display for StoreCorruption {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "Procedural-memory database is unreadable: {}", self.0)
    }
}

impl std::error::Error for StoreCorruption {}

fn corrupt(e: impl std::fmt::Display) -> StoreCorruption {
    StoreCorruption(e.to_string())
}

/// What the store reads or writes can fail on invalid input or an unreadable bank.
#[derive(Debug)]
pub enum StoreError {
    /// The write breaks an invariant (foreign workflow, duplicate, dangling reference, bad value).
    Invalid(Invalid),
    Corrupt(StoreCorruption),
}

impl std::fmt::Display for StoreError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Invalid(why) => why.fmt(f),
            Self::Corrupt(c) => c.fmt(f),
        }
    }
}

impl std::error::Error for StoreError {}

impl From<Invalid> for StoreError {
    fn from(why: Invalid) -> Self {
        Self::Invalid(why)
    }
}

impl From<StoreCorruption> for StoreError {
    fn from(c: StoreCorruption) -> Self {
        Self::Corrupt(c)
    }
}

const HAS_TRACE: &str = "SELECT 1 FROM procedure_trace WHERE receipt_key = ?";
const HAS_FOLD: &str = "SELECT 1 FROM procedure_fold WHERE receipt_key = ?";
const HAS_ARTIFACT: &str = "SELECT 1 FROM procedure_artifact WHERE digest = ?";

fn exists(conn: &Connection, sql: &str, key: &[&dyn ToSql]) -> Result<bool, StoreCorruption> {
    conn.prepare_cached(sql)
        .and_then(|mut s| s.exists(key))
        .map_err(corrupt)
}

/// What folding a bank writes: the new records of each operation that changes, and the runs that are in them.
struct Folding {
    records: BTreeMap<String, Vec<ProcedureTrace>>,
    folded: Vec<fold::Run>,
    /// When the newest folded run finished.
    until: Option<i64>,
}

/// The mark a folded receipt leaves: 64 bits of its key's digest.
fn mark_of(key: &str) -> i64 {
    let digest = sha256_hex(key.as_bytes());
    u64::from_str_radix(&digest[..16], 16).expect("a digest is hexadecimal") as i64
}

fn is_marked(conn: &Connection, key: &str) -> Result<bool, StoreCorruption> {
    exists(
        conn,
        "SELECT 1 FROM procedure_folded WHERE receipt = ?",
        &[&mark_of(key)],
    )
}

fn mark(conn: &Connection, key: &str) -> Result<(), StoreCorruption> {
    conn.prepare_cached("INSERT OR IGNORE INTO procedure_folded (receipt) VALUES (?)")
        .and_then(|mut s| s.execute([mark_of(key)]))
        .map(|_| ())
        .map_err(corrupt)
}

/// Whether the bank holds the receipt under `key`, whole or folded.
fn holds_receipt(conn: &Connection, key: &str) -> Result<bool, StoreCorruption> {
    Ok(exists(conn, HAS_TRACE, &[&key])?
        || exists(conn, HAS_FOLD, &[&key])?
        || is_marked(conn, key)?)
}

/// Durable, workflow-owned procedural catalogue in SQLite.
#[derive(Debug)]
pub struct SqlProcedureStore {
    pub workflow_id: String,
    conn: Connection,
}

impl SqlProcedureStore {
    pub fn open(workflow_id: &str, conn: Connection) -> Result<Self, StoreError> {
        bank_key(workflow_id)?;
        conn.execute_batch(SCHEMA)
            .map_err(|e| StoreError::Corrupt(corrupt(e)))?;
        let mut store = Self {
            workflow_id: workflow_id.into(),
            conn,
        };
        store.upgrade()?;
        Ok(store)
    }

    /// Brings a bank of version 0 to [`SCHEMA_VERSION`], in one transaction: a receipt whose key ended in a hash of what was said is named
    /// by today's key, and so is what cites it. No receipt changes. A row that cannot be read is left for the reader to report.
    fn upgrade(&mut self) -> Result<(), StoreCorruption> {
        let version =
            |c: &Connection| c.query_row::<i64, _, _>("PRAGMA user_version", [], |r| r.get(0));
        if version(&self.conn).map_err(corrupt)? != 0 {
            return Ok(());
        }
        let tx = self
            .conn
            .transaction_with_behavior(TransactionBehavior::Immediate)
            .map_err(corrupt)?;
        // Another opener may have done it while this one waited for the lock.
        if version(&tx).map_err(corrupt)? != 0 {
            return Ok(());
        }
        let bodies: Vec<String> = tx
            .prepare("SELECT body FROM procedure_trace")
            .and_then(|mut s| s.query_map([], |r| r.get(0))?.collect())
            .map_err(corrupt)?;
        for body in bodies {
            let Ok(trace) = serde_json::from_str::<ProcedureTrace>(&body) else {
                continue;
            };
            let key = trace.receipt_key();
            let was = trace.receipt_key_with(former::text_hash_hex);
            if was == key {
                continue;
            }
            tx.execute(
                "UPDATE procedure_trace SET receipt_key = ? WHERE receipt_key = ?",
                [&key, &was],
            )
            .map_err(corrupt)?;
            tx.execute(
                "UPDATE procedure_evidence SET receipt_id = ?1, body = json_set(body, '$.receiptId', ?1) WHERE receipt_id = ?2",
                [&key, &was],
            )
            .map_err(corrupt)?;
        }
        tx.execute_batch(&format!("PRAGMA user_version = {SCHEMA_VERSION}"))
            .map_err(corrupt)?;
        tx.commit().map_err(corrupt)
    }

    pub fn open_in_memory(workflow_id: &str) -> Result<Self, StoreError> {
        Self::open(
            workflow_id,
            Connection::open_in_memory().map_err(|e| StoreError::Corrupt(corrupt(e)))?,
        )
    }

    fn revision(conn: &Connection) -> Result<i64, StoreCorruption> {
        let v: Option<String> = conn
            .query_row(
                "SELECT value FROM procedure_meta WHERE key = 'revision'",
                [],
                |r| r.get(0),
            )
            .optional()
            .map_err(corrupt)?;
        v.map_or(Ok(0), |t| t.parse().map_err(corrupt))
    }

    fn bodies<T: for<'de> Deserialize<'de>>(
        conn: &Connection,
        sql: &str,
    ) -> Result<Vec<T>, StoreCorruption> {
        let mut stmt = conn.prepare(sql).map_err(corrupt)?;
        let rows = stmt
            .query_map([], |r| r.get::<_, String>(0))
            .map_err(corrupt)?;
        let mut out = Vec::new();
        for body in rows {
            out.push(serde_json::from_str(&body.map_err(corrupt)?).map_err(corrupt)?);
        }
        Ok(out)
    }

    fn read_conn(
        workflow_id: &str,
        conn: &Connection,
    ) -> Result<ProcedureSnapshot, StoreCorruption> {
        let traces: Vec<ProcedureTrace> = [
            Self::bodies(conn, "SELECT body FROM procedure_fold ORDER BY rowid")?,
            Self::bodies(conn, "SELECT body FROM procedure_trace ORDER BY rowid")?,
        ]
        .concat();
        let snapshot = ProcedureSnapshot {
            revision: Self::revision(conn)?,
            definitions: Self::bodies(
                conn,
                "SELECT body FROM procedure_definition ORDER BY rowid",
            )?,
            evidence: Self::bodies(conn, "SELECT body FROM procedure_evidence ORDER BY rowid")?,
            traces,
            artifacts: Self::bodies(conn, "SELECT body FROM procedure_artifact ORDER BY rowid")?,
        };
        // Decode without trust: an invalid, foreign or dangling record makes the bank unreadable.
        validate_snapshot(workflow_id, &snapshot).map_err(corrupt)?;
        for a in &snapshot.artifacts {
            a.verify().map_err(corrupt)?;
        }
        Ok(snapshot)
    }

    pub fn read(&self) -> Result<ProcedureSnapshot, StoreCorruption> {
        Self::read_conn(&self.workflow_id, &self.conn)
    }

    /// False on revision conflict; an invalid or cross-bank write is an error and changes nothing.
    pub fn commit(
        &mut self,
        expected_revision: i64,
        mutation: &ProcedureMutation,
    ) -> Result<bool, StoreError> {
        let tx = self
            .conn
            .transaction_with_behavior(TransactionBehavior::Immediate)
            .map_err(|e| StoreError::Corrupt(corrupt(e)))?;
        if Self::revision(&tx)? != expected_revision {
            return Ok(false);
        }
        Self::insert(&self.workflow_id, tx, mutation)?;
        Ok(true)
    }

    /// Adds the receipts and artifacts of `mutation` the bank does not hold yet, looked up by key, so recording one
    /// receipt reads one row and not the bank. False when it held them all and nothing changed.
    pub fn add_missing(&mut self, mutation: &ProcedureMutation) -> Result<bool, StoreError> {
        let tx = self
            .conn
            .transaction_with_behavior(TransactionBehavior::Immediate)
            .map_err(|e| StoreError::Corrupt(corrupt(e)))?;
        let mut fresh = mutation.clone();
        let (mut known, mut failed) = (HashSet::new(), None);
        let mut new_row = |held: Result<bool, StoreCorruption>, key: String| {
            let held = held.unwrap_or_else(|e| {
                failed = Some(e);
                true
            });
            !held && known.insert(key)
        };
        fresh
            .traces_to_add
            .retain(|t| new_row(holds_receipt(&tx, &t.receipt_key()), t.receipt_key()));
        fresh
            .artifacts_to_add
            .retain(|a| new_row(exists(&tx, HAS_ARTIFACT, &[&a.digest]), a.digest.clone()));
        if let Some(e) = failed {
            return Err(e.into());
        }
        if fresh.is_empty() {
            return Ok(false);
        }
        Self::insert(&self.workflow_id, tx, &fresh)?;
        Ok(true)
    }

    /// Checks `mutation` against the invariants, the bank's rows looked up by key, then writes its rows and commits.
    fn insert(
        workflow_id: &str,
        tx: Transaction<'_>,
        mutation: &ProcedureMutation,
    ) -> Result<(), StoreError> {
        if mutation.is_empty() {
            return Err(EMPTY.into());
        }
        let records = ProcedureSnapshot {
            revision: 0,
            definitions: mutation.definitions_to_add.clone(),
            evidence: mutation.evidence_to_add.clone(),
            traces: mutation.traces_to_add.clone(),
            artifacts: mutation.artifacts_to_add.clone(),
        };
        validate_records(workflow_id, &records)?;
        for a in &records.artifacts {
            a.verify()?;
        }
        let refuse = |held: bool, why: Invalid| {
            if held {
                Err(StoreError::Invalid(why))
            } else {
                Ok(())
            }
        };
        const HAS_DEFINITION: &str = "SELECT 1 FROM procedure_definition WHERE ref = ?";
        for d in &records.definitions {
            refuse(
                exists(&tx, HAS_DEFINITION, &[&d.reference.key()])?,
                VERSION_HELD,
            )?;
        }
        for e in &records.evidence {
            refuse(
                exists(
                    &tx,
                    "SELECT 1 FROM procedure_evidence WHERE id = ?",
                    &[&e.id],
                )?,
                EVIDENCE_HELD,
            )?;
            refuse(
                exists(
                    &tx,
                    "SELECT 1 FROM procedure_evidence WHERE procedure_ref = ? AND receipt_id = ?",
                    &[&e.procedure.key(), &e.receipt_id],
                )?,
                USE_HELD,
            )?;
            let defined = records
                .definitions
                .iter()
                .any(|d| d.reference == e.procedure)
                || exists(&tx, HAS_DEFINITION, &[&e.procedure.key()])?;
            refuse(!defined, DANGLING)?;
        }
        for t in &records.traces {
            refuse(holds_receipt(&tx, &t.receipt_key())?, RECEIPT_HELD)?;
        }
        for a in &records.artifacts {
            refuse(exists(&tx, HAS_ARTIFACT, &[&a.digest])?, SOURCE_HELD)?;
        }
        let revision = Self::revision(&tx)? + 1;
        let db = |e: rusqlite::Error| StoreError::Corrupt(corrupt(e));
        let json = |v: &dyn Fn() -> Result<String, serde_json::Error>| {
            v().map_err(|e| StoreError::Corrupt(corrupt(e)))
        };
        for d in &mutation.definitions_to_add {
            let body = json(&|| serde_json::to_string(d))?;
            tx.execute(
                "INSERT INTO procedure_definition (ref, body) VALUES (?, ?)",
                params![d.reference.key(), body],
            )
            .map_err(db)?;
        }
        for e in &mutation.evidence_to_add {
            let body = json(&|| serde_json::to_string(e))?;
            tx.execute(
                "INSERT INTO procedure_evidence (id, procedure_ref, receipt_id, body) VALUES (?, ?, ?, ?)",
                params![e.id, e.procedure.key(), e.receipt_id, body],
            )
            .map_err(db)?;
        }
        let mut folded: Vec<ProcedureTrace> = Vec::new();
        for t in &mutation.traces_to_add {
            if t.folded.is_some() {
                folded.push(t.clone());
                continue;
            }
            if Self::review_folded(workflow_id, &tx, t)? {
                continue;
            }
            tx.execute(
                "INSERT INTO procedure_trace (receipt_key, body, operation) VALUES (?, ?, ?)",
                params![t.receipt_key(), t.to_json(), t.operation],
            )
            .map_err(db)?;
        }
        if mutation.traces_to_add.iter().any(|t| t.operation.is_some()) {
            Self::fold_runs(workflow_id, &tx, folded)?;
        }
        for a in &mutation.artifacts_to_add {
            let body = json(&|| serde_json::to_string(a))?;
            tx.execute(
                "INSERT INTO procedure_artifact (digest, body) VALUES (?, ?)",
                params![a.digest, body],
            )
            .map_err(db)?;
        }
        tx.execute(
            "INSERT OR REPLACE INTO procedure_meta (key, value) VALUES ('revision', ?)",
            params![revision.to_string()],
        )
        .map_err(db)?;
        tx.commit().map_err(db)
    }

    /// The folded runs of `operation`.
    fn records(
        workflow_id: &str,
        conn: &Connection,
        operation: &str,
    ) -> Result<Vec<ProcedureTrace>, StoreCorruption> {
        Self::receipts_of(
            workflow_id,
            conn,
            "SELECT body FROM procedure_fold WHERE operation = ? ORDER BY rowid",
            operation,
        )
    }

    fn write_record(conn: &Connection, t: &ProcedureTrace) -> Result<(), StoreCorruption> {
        conn.prepare_cached(
            "INSERT INTO procedure_fold (receipt_key, body, operation) VALUES (?, ?, ?)",
        )
        .and_then(|mut s| s.execute(params![t.receipt_key(), t.to_json(), t.operation]))
        .map(|_| ())
        .map_err(corrupt)
    }

    /// Writes `records` in place of the folded runs held for `operation`.
    fn write_records(
        conn: &Connection,
        operation: &str,
        records: &[ProcedureTrace],
    ) -> Result<(), StoreCorruption> {
        conn.execute(
            "DELETE FROM procedure_fold WHERE operation = ?",
            [operation],
        )
        .map_err(corrupt)?;
        records.iter().try_for_each(|t| Self::write_record(conn, t))
    }

    /// Counts `t` in the folded runs when it is a review of one of them. False when it is anything else, to be stored.
    fn review_folded(
        workflow_id: &str,
        conn: &Connection,
        t: &ProcedureTrace,
    ) -> Result<bool, StoreCorruption> {
        let Some(operation) = t.operation.as_deref() else {
            return Ok(false);
        };
        if t.phase != ProcedureTracePhase::Verification {
            return Ok(false);
        }
        let marked = |phase, verification| {
            let mut other = t.clone();
            other.phase = phase;
            other.outcome = ProcedureTraceOutcome::Completed;
            other.verification = verification;
            is_marked(conn, &other.receipt_key())
        };
        use ProcedureTraceVerification::{Rejected, Unknown, Verified};
        if !marked(ProcedureTracePhase::Reconcile, Unknown)?
            && !marked(ProcedureTracePhase::Dispatch, Unknown)?
        {
            return Ok(false);
        }
        // One rejection outweighs any approval, whichever came first.
        let counted = if marked(ProcedureTracePhase::Verification, Rejected)? {
            true
        } else {
            let was = if marked(ProcedureTracePhase::Verification, Verified)? {
                Verified
            } else {
                Unknown
            };
            // Runs that cannot be read are not changed; the review is kept whole.
            let Ok(mut records) = Self::records(workflow_id, conn, operation) else {
                return Ok(false);
            };
            let found = fold::review(&mut records, t, was);
            if found {
                Self::write_records(conn, operation, &records)?;
            }
            found
        };
        if counted {
            mark(conn, &t.receipt_key())?;
        }
        Ok(counted)
    }

    /// Folds every finished run but the bank's newest [`fold::WHOLE`], and `incoming`, runs another bank or an archive had
    /// folded. What is read is what the folded bank holds: the whole receipts, and the records of the operations that change.
    /// A bank whose rows cannot be read still records: nothing is folded in it, and reading it is the error it was.
    fn fold_runs(
        workflow_id: &str,
        conn: &Connection,
        incoming: Vec<ProcedureTrace>,
    ) -> Result<(), StoreCorruption> {
        let Ok(plan) = Self::folding(workflow_id, conn, &incoming) else {
            for t in &incoming {
                Self::write_record(conn, t)?;
            }
            return Ok(());
        };
        for (operation, records) in &plan.records {
            Self::write_records(conn, operation, records)?;
        }
        for run in &plan.folded {
            for t in &run.receipts {
                let key = t.receipt_key();
                conn.prepare_cached("DELETE FROM procedure_trace WHERE receipt_key = ?")
                    .and_then(|mut s| s.execute([&key]))
                    .map_err(corrupt)?;
                // A workflow's own tasks are reported again when it is picked up after a restart; an agent's call is not.
                if !run.is_agent_call() {
                    mark(conn, &key)?;
                }
            }
        }
        if let Some(until) = plan.until {
            conn.execute(
                "INSERT OR REPLACE INTO procedure_meta (key, value) VALUES ('folded_until', ?)",
                [until.to_string()],
            )
            .map_err(corrupt)?;
        }
        Ok(())
    }

    /// What [`Self::fold_runs`] is to write. Changes nothing.
    fn folding(
        workflow_id: &str,
        conn: &Connection,
        incoming: &[ProcedureTrace],
    ) -> Result<Folding, StoreCorruption> {
        let said: Vec<ProcedureTrace> = Self::bodies(
            conn,
            "SELECT body FROM procedure_trace WHERE operation IS NOT NULL ORDER BY rowid",
        )?;
        let mut runs = fold::finished(&said);
        let old = runs.len().saturating_sub(fold::WHOLE);
        let until: Option<String> = conn
            .query_row(
                "SELECT value FROM procedure_meta WHERE key = 'folded_until'",
                [],
                |r| r.get(0),
            )
            .optional()
            .map_err(corrupt)?;
        let until: Option<i64> = until.map(|t| t.parse()).transpose().map_err(corrupt)?;
        let mut fresh: BTreeMap<String, Vec<ProcedureTrace>> = BTreeMap::new();
        for t in incoming {
            let operation = t.operation.clone().unwrap_or_default();
            fresh.entry(operation).or_default().push(t.clone());
        }
        for (i, run) in runs.iter().enumerate().take(old) {
            // A run older than one already folded has lost sight of what came right after it.
            let followed = until.is_none_or(|u| run.used.at >= u);
            fresh
                .entry(run.used.operation.clone())
                .or_default()
                .push(fold::record_of(&runs, i, followed));
        }
        let mut records = BTreeMap::new();
        for (operation, new) in fresh {
            let mut all = Self::records(workflow_id, conn, &operation)?;
            all.extend(new);
            let boundaries = fold::boundaries(&operation, &said, &all);
            records.insert(operation, fold::merge(all, &boundaries));
        }
        runs.truncate(old);
        Ok(Folding {
            until: runs.last().map(|r| r.used.at).max(until),
            folded: runs,
            records,
        })
    }

    /// Every named operation the bank holds receipts for, with how many records are stored for it (the runs folded into one
    /// are one). Read from the index, not by loading the receipts.
    pub fn trace_operations(&self) -> Result<BTreeMap<String, usize>, StoreCorruption> {
        let mut stmt = self
            .conn
            .prepare("SELECT operation, COUNT(*) FROM (SELECT operation FROM procedure_trace WHERE operation IS NOT NULL UNION ALL SELECT operation FROM procedure_fold) GROUP BY operation")
            .map_err(corrupt)?;
        let rows = stmt
            .query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, i64>(1)?)))
            .map_err(corrupt)?;
        let mut out = BTreeMap::new();
        for row in rows {
            let (op, n) = row.map_err(corrupt)?;
            out.insert(op, n as usize);
        }
        Ok(out)
    }

    /// Every receipt stored for `operation`: its folded runs, then the whole ones, oldest first. Nothing is capped. A receipt
    /// of another workflow, or one filed under an operation it does not name, makes the bank unreadable.
    pub fn traces_for(&self, operation: &str) -> Result<Vec<ProcedureTrace>, StoreCorruption> {
        let mut out = Self::records(&self.workflow_id, &self.conn, operation)?;
        out.extend(Self::receipts_of(
            &self.workflow_id,
            &self.conn,
            "SELECT body FROM procedure_trace WHERE operation = ? ORDER BY rowid",
            operation,
        )?);
        Ok(out)
    }

    fn receipts_of(
        workflow_id: &str,
        conn: &Connection,
        sql: &str,
        operation: &str,
    ) -> Result<Vec<ProcedureTrace>, StoreCorruption> {
        let mut stmt = conn.prepare_cached(sql).map_err(corrupt)?;
        let rows = stmt
            .query_map([operation], |r| r.get::<_, String>(0))
            .map_err(corrupt)?;
        let mut out = Vec::new();
        for body in rows {
            let t = ProcedureTrace::from_json(&body.map_err(corrupt)?).map_err(corrupt)?;
            if t.workflow_id != workflow_id || t.operation.as_deref() != Some(operation) {
                return Err(corrupt(
                    "A stored receipt does not belong to this bank and operation",
                ));
            }
            out.push(t);
        }
        Ok(out)
    }

    /// The artifact with `digest`, checked against its own content, or none.
    pub fn artifact(&self, digest: &str) -> Result<Option<ProcedureArtifact>, StoreCorruption> {
        let body: Option<String> = self
            .conn
            .query_row(
                "SELECT body FROM procedure_artifact WHERE digest = ?",
                [digest],
                |r| r.get(0),
            )
            .optional()
            .map_err(corrupt)?;
        let Some(body) = body else { return Ok(None) };
        let a: ProcedureArtifact = serde_json::from_str(&body).map_err(corrupt)?;
        a.validate().map_err(corrupt)?;
        a.verify().map_err(corrupt)?;
        Ok(Some(a))
    }
}

/// The banks a workflow's habits can form from: its own, its ancestors', and, read-only, those of the other
/// workflows of its project (the reach of memory recall), as the caller's lineage decides. A bank that
/// cannot be read is an error, so its habits are never taken for none. Every run counts, folded or whole. Runs fold inside their own bank
/// only: a workflow never writes another's.
#[derive(Debug)]
pub struct HabitReach<'a> {
    pub banks: Vec<&'a SqlProcedureStore>,
}

impl HabitReach<'_> {
    /// Every named operation in reach, with the number of records stored for it across the banks.
    pub fn operations(&self) -> Result<BTreeMap<String, usize>, StoreCorruption> {
        let mut counts: BTreeMap<String, usize> = BTreeMap::new();
        for bank in &self.banks {
            for (op, n) in bank.trace_operations()? {
                *counts.entry(op).or_default() += n;
            }
        }
        Ok(counts)
    }

    /// Every record for `operation` in reach, none dropped.
    pub fn traces_for(&self, operation: &str) -> Result<Vec<ProcedureTrace>, StoreCorruption> {
        let mut out = Vec::new();
        for bank in &self.banks {
            out.extend(bank.traces_for(operation)?);
        }
        Ok(out)
    }

    /// The artifact with `digest` from the banks in reach, checked against its own content, or none.
    pub fn artifact(&self, digest: &str) -> Result<Option<ProcedureArtifact>, StoreCorruption> {
        for bank in &self.banks {
            if let Some(found) = bank.artifact(digest)? {
                return Ok(Some(found));
            }
        }
        Ok(None)
    }

    /// The habits formed, one operation's receipts in memory at a time (plus those of the alternative an
    /// override names). Equal to forming from every receipt at once.
    pub fn formed_habits(
        &self,
        settings: HabitSettings,
    ) -> Result<Vec<FormedHabit>, StoreCorruption> {
        let mut kept: Vec<FormedHabit> = Vec::new();
        for operation in self.operations()?.keys() {
            let own = self.traces_for(operation)?;
            let mut alternatives: Vec<String> = own
                .iter()
                .filter_map(|t| t.deliberation.as_ref()?.alternative_operation.clone())
                .filter(|a| a != operation)
                .collect();
            let mut seen = HashSet::new();
            alternatives.retain(|a| seen.insert(a.clone()));
            let mut all = own;
            for alt in &alternatives {
                all.extend(self.traces_for(alt)?);
            }
            let Some(formed) = formation::form(&all, settings)
                .into_iter()
                .find(|h| h.operation == *operation)
            else {
                continue;
            };
            kept.push(formed);
        }
        kept.sort_by(formation::habit_order);
        Ok(kept)
    }

    /// The newest `limit` log lines for `operation` (all operations when none), one operation's receipts at a time.
    pub fn habit_entries(
        &self,
        operation: Option<&str>,
        limit: usize,
    ) -> Result<Vec<HabitLogEntry>, StoreCorruption> {
        let mut kept: Vec<HabitLogEntry> = Vec::new();
        for name in self.operations()?.keys() {
            if operation.is_some_and(|o| o != name) {
                continue;
            }
            kept.extend(log::entries(&self.traces_for(name)?, Some(name), limit));
            kept.sort_by(log::order);
            kept.truncate(limit);
        }
        Ok(kept)
    }

    /// One compact record per finished execution, for readers that look across a run.
    pub fn executions(&self) -> Result<Vec<formation::Execution>, StoreCorruption> {
        let mut out = Vec::new();
        for op in self.operations()?.keys() {
            out.extend(formation::executions(&self.traces_for(op)?));
        }
        Ok(out)
    }

    /// The sequences formed across the banks in reach.
    pub fn sequences(
        &self,
        settings: HabitSettings,
    ) -> Result<Vec<sequences::FormedSequence>, StoreCorruption> {
        Ok(sequences::form_from(&self.executions()?, settings))
    }
}

/// Durable record that a replay attempt has begun, so an interrupted one is never sent a second time. A
/// call whose attempt is already here may have taken effect, so it is uncertain, never sent again. Unlike
/// Kotlin's settings-backed journal, nothing is dropped from it: attempts are kept forever.
pub trait AttemptJournal {
    /// Records `attempt` and returns true when it was new; false when it had already begun. The record is
    /// durable before this returns.
    fn begin(&mut self, attempt: &str) -> bool;
}

#[derive(Debug, Default)]
pub struct InMemoryAttemptJournal {
    seen: HashSet<String>,
}

impl AttemptJournal for InMemoryAttemptJournal {
    fn begin(&mut self, attempt: &str) -> bool {
        self.seen.insert(attempt.to_string())
    }
}

/// An attempt journal in SQLite (`mcp_action_attempt`); the write is committed before `begin` returns. A
/// journal that cannot be written reports the attempt as already begun: when in doubt, nothing is sent.
#[derive(Debug)]
pub struct SqlAttemptJournal {
    conn: Connection,
}

impl SqlAttemptJournal {
    pub fn open(conn: Connection) -> Result<Self, rusqlite::Error> {
        conn.execute_batch(
            "CREATE TABLE IF NOT EXISTS mcp_action_attempt (attempt TEXT NOT NULL PRIMARY KEY);",
        )?;
        Ok(Self { conn })
    }
}

impl AttemptJournal for SqlAttemptJournal {
    fn begin(&mut self, attempt: &str) -> bool {
        matches!(
            self.conn.execute(
                "INSERT OR IGNORE INTO mcp_action_attempt (attempt) VALUES (?)",
                [attempt]
            ),
            Ok(1)
        )
    }
}

#[cfg(test)]
mod tests;
