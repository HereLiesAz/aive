//! The memory layer across the boundary, slice 1 of `docs/RUST-MEMORY-SWITCHOVER.md`: read-only recall over a bank file.
//!
//! Kotlin passes the path of a bank (`Memory.sq`'s SQLite file, which it still writes) and a query; Rust opens its own
//! read-only connection for the call, runs `aive_memory::recall::GraphRecall::grip` (lexical and tag recall, no embedder,
//! no WordNet) and returns flat hit records. Nothing is written and nothing is created: a missing file is an error.
//! Kotlin's oracle is `GraphMemoryTool.grip`; `NativeCoreParityTest` keeps them equal.

use crate::FfiError;
use aive_memory::bank::budget::BankBudget;
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::bank::{MemoryError, MemoryNode};
use aive_memory::recall::{
    GraphRecall, MemoryQuery, MemoryRecallHit, MemoryResolution, RecallBank,
};
use std::path::Path;
use std::sync::Arc;

/// Which kind of node a recall returns (Kotlin `MemoryResolution`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum RecallResolution {
    /// Category nodes.
    Category,
    /// Summary nodes.
    Summary,
    /// Phrase nodes.
    Phrase,
    /// Noun, verb and category tags (Kotlin's default).
    Tag,
    /// Retained context.
    Context,
}

/// A free-text recall query (Kotlin `MemoryQuery`).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct RecallQuery {
    /// The words asked for; blank is refused.
    pub text: String,
    /// The kind of node to return.
    pub resolution: RecallResolution,
    /// How many hits at most.
    pub max_results: u32,
    /// Whether divergent partners come back with each hit.
    pub include_conflicts: bool,
    /// Hard scope: only memories of this project's episodes.
    pub project_id: Option<String>,
    /// Affinity: this workflow run.
    pub workflow_run_id: Option<String>,
    /// Affinity: this workflow definition.
    pub workflow_definition_id: Option<String>,
    /// Affinity: this task run.
    pub task_run_id: Option<String>,
    /// Affinity: this task definition.
    pub task_definition_id: Option<String>,
    /// Affinity: this role.
    pub role_id: Option<String>,
    /// Normalized variants of the query's words that count at reduced weight.
    pub expansion_terms: Vec<String>,
    /// As of: only memories valid at this epoch millisecond; `None` is current memories.
    pub valid_at_epoch_millis: Option<i64>,
}

/// One recalled memory (the fields of Kotlin `MemoryRecallHit` a caller reads; the rest is looked up by id).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct RecallHit {
    /// The memory's id.
    pub node_id: String,
    /// The node kind's name (Kotlin `MemoryNodeKind`).
    pub kind: String,
    /// The memory's text.
    pub text: String,
    /// The fused relevance.
    pub score: f32,
    /// Divergent partners, in order.
    pub conflict_ids: Vec<String>,
    /// Deliberations on the conflicts, in order.
    pub deliberation_ids: Vec<String>,
    /// The hit's place in its episode's summary tree, root first.
    pub outline_ids: Vec<String>,
    /// The ids of the links delivered with the hit, in order.
    pub pair_edge_ids: Vec<String>,
    /// When the memory stopped being valid, if it did.
    pub valid_until_epoch_millis: Option<i64>,
}

/// The most hits one call returns.
pub const MAX_RESULTS: u32 = 10_000;

fn refused(e: MemoryError) -> FfiError {
    FfiError::Memory {
        reason: e.to_string(),
    }
}

impl From<RecallResolution> for MemoryResolution {
    fn from(r: RecallResolution) -> Self {
        match r {
            RecallResolution::Category => Self::Category,
            RecallResolution::Summary => Self::Summary,
            RecallResolution::Phrase => Self::Phrase,
            RecallResolution::Tag => Self::Tag,
            RecallResolution::Context => Self::Context,
        }
    }
}

fn ids(nodes: &[Arc<MemoryNode>]) -> Vec<String> {
    nodes.iter().map(|n| n.id.value.clone()).collect()
}

fn hit(h: &MemoryRecallHit) -> RecallHit {
    RecallHit {
        node_id: h.node.id.value.clone(),
        kind: format!("{:?}", h.node.kind),
        text: h.node.text.clone(),
        score: h.score,
        conflict_ids: ids(&h.conflicts),
        deliberation_ids: ids(&h.deliberations),
        outline_ids: ids(&h.outline),
        pair_edge_ids: h
            .pair_summaries
            .iter()
            .map(|p| p.edge_id.value.clone())
            .collect(),
        valid_until_epoch_millis: h.valid_until_epoch_millis,
    }
}

/// Recall over the bank file at `path`, read-only (`aive_memory::recall::GraphRecall::grip`, Kotlin `GraphMemoryTool.grip`
/// with no embedder). One crossing in and out; the bank is read under a budget of its own for the call.
#[uniffi::export]
pub fn recall_bank(path: String, query: RecallQuery) -> Result<Vec<RecallHit>, FfiError> {
    let mut q = MemoryQuery::new(&query.text).map_err(refused)?;
    q.resolution = query.resolution.into();
    // Capped: recall multiplies it, which overflows a 32-bit usize (armv7 Android) for a huge request.
    q.max_results = query.max_results.min(MAX_RESULTS) as usize;
    q.include_conflicts = query.include_conflicts;
    q.scope.project_id = query.project_id;
    q.scope.workflow_run_id = query.workflow_run_id;
    q.scope.workflow_definition_id = query.workflow_definition_id;
    q.scope.task_run_id = query.task_run_id;
    q.scope.task_definition_id = query.task_definition_id;
    q.scope.role_id = query.role_id;
    q.expansion_terms = query.expansion_terms;
    q.valid_at_epoch_millis = query.valid_at_epoch_millis;
    let store = SqlMemoryStore::open_read_only(Path::new(&path), true).map_err(refused)?;
    let recall = GraphRecall::new(
        vec![RecallBank {
            identity: path,
            store: Arc::new(store),
        }],
        Arc::new(BankBudget::default()),
    );
    let bundle = recall.grip(&q).map_err(refused)?;
    Ok(bundle.hits.iter().map(hit).collect())
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::Value;

    const FIXTURES: &str = concat!(env!("CARGO_MANIFEST_DIR"), "/../aive-memory/tests/fixtures");

    /// The oracle's rows (written by the real Kotlin tool's generator) in a bank file of the schema the store writes.
    fn oracle_bank(dir: &tempfile::TempDir) -> String {
        fn bodies<T: serde::de::DeserializeOwned>(c: &rusqlite::Connection, table: &str) -> Vec<T> {
            let mut s = c
                .prepare(&format!("SELECT body FROM {table} ORDER BY rowid"))
                .unwrap();
            s.query_map([], |r| r.get::<_, String>(0))
                .unwrap()
                .map(|b| serde_json::from_str(&b.unwrap()).unwrap())
                .collect()
        }
        let kotlin = rusqlite::Connection::open_with_flags(
            format!("{FIXTURES}/recall-oracle/bank.db"),
            rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY,
        )
        .unwrap();
        let path = dir.path().join("bank.db");
        let store = SqlMemoryStore::open(&path, false).unwrap();
        let m = aive_memory::bank::MemoryStoreMutation {
            episodes_to_add: bodies(&kotlin, "memory_episode"),
            sections_to_add: bodies(&kotlin, "memory_section"),
            nodes_to_add: bodies(&kotlin, "memory_node"),
            edges_to_add: bodies(&kotlin, "memory_edge"),
            ..Default::default()
        };
        assert!(store.commit(0, &m).unwrap());
        // The version Kotlin's SQLDelight writes: no `.sqm` migrations exist, so the schema version is 1.
        let c = rusqlite::Connection::open(&path).unwrap();
        let v: i64 = c
            .query_row("PRAGMA user_version", [], |r| r.get(0))
            .unwrap();
        assert_eq!(v, 1);
        path.to_string_lossy().into_owned()
    }

    fn resolution(name: &str) -> RecallResolution {
        match name {
            "Category" => RecallResolution::Category,
            "Summary" => RecallResolution::Summary,
            "Phrase" => RecallResolution::Phrase,
            "Tag" => RecallResolution::Tag,
            _ => RecallResolution::Context,
        }
    }

    fn ids(v: &Value) -> Vec<String> {
        v.as_array()
            .unwrap()
            .iter()
            .map(|x| x.as_str().unwrap().to_string())
            .collect()
    }

    #[test]
    fn recall_bank_answers_as_the_kotlin_tool_did_over_the_oracle_bank() {
        let oracle: Value = serde_json::from_str(
            &std::fs::read_to_string(format!("{FIXTURES}/recall-oracle/expected.json")).unwrap(),
        )
        .unwrap();
        let dir = tempfile::tempdir().unwrap();
        let path = oracle_bank(&dir);
        let mut checked = 0;
        for case in oracle["cases"].as_array().unwrap() {
            if case["op"] != "grip" || case["embedder"].as_bool().unwrap() {
                continue;
            }
            let hits = recall_bank(
                path.clone(),
                RecallQuery {
                    text: case["text"].as_str().unwrap().to_string(),
                    resolution: resolution(case["resolution"].as_str().unwrap()),
                    max_results: case["max"].as_u64().unwrap() as u32,
                    include_conflicts: case["conflicts"].as_bool().unwrap(),
                    project_id: case["project"].as_str().map(str::to_string),
                    workflow_run_id: None,
                    workflow_definition_id: None,
                    task_run_id: None,
                    task_definition_id: None,
                    role_id: None,
                    expansion_terms: case["expansion"]
                        .as_str()
                        .unwrap()
                        .split(',')
                        .filter(|s| !s.is_empty())
                        .map(str::to_string)
                        .collect(),
                    valid_at_epoch_millis: case["validAt"].as_i64(),
                },
            )
            .unwrap();
            let want = case["hits"].as_array().unwrap();
            assert_eq!(hits.len(), want.len(), "{case}");
            for (h, e) in hits.iter().zip(want) {
                assert_eq!(h.node_id, e["id"].as_str().unwrap(), "{case}");
                assert!((h.score - e["score"].as_f64().unwrap() as f32).abs() <= 1e-6);
                assert_eq!(h.conflict_ids, ids(&e["conflicts"]));
                assert_eq!(h.deliberation_ids, ids(&e["deliberations"]));
                assert_eq!(h.outline_ids, ids(&e["outline"]));
                assert_eq!(h.pair_edge_ids, ids(&e["pairs"]));
                assert_eq!(h.valid_until_epoch_millis, e["validUntil"].as_i64());
            }
            checked += 1;
        }
        assert!(checked >= 10, "only {checked} cases ran");
    }

    #[test]
    fn a_bank_of_another_schema_version_is_refused() {
        // The recall-oracle fixture is from an older Kotlin jar (user_version 4; tests/fixtures/README.md), not a bank the current store writes.
        let q = RecallQuery {
            text: "gradle".into(),
            resolution: RecallResolution::Tag,
            max_results: 12,
            include_conflicts: true,
            project_id: None,
            workflow_run_id: None,
            workflow_definition_id: None,
            task_run_id: None,
            task_definition_id: None,
            role_id: None,
            expansion_terms: vec![],
            valid_at_epoch_millis: None,
        };
        let old = format!("{FIXTURES}/recall-oracle/bank.db");
        assert!(matches!(recall_bank(old, q), Err(FfiError::Memory { .. })));
    }

    #[test]
    fn a_missing_bank_is_refused_and_not_created() {
        let dir = std::env::temp_dir().join("aive-ffi-missing-bank-test.db");
        let _ = std::fs::remove_file(&dir);
        let q = RecallQuery {
            text: "gradle".into(),
            resolution: RecallResolution::Tag,
            max_results: 12,
            include_conflicts: true,
            project_id: None,
            workflow_run_id: None,
            workflow_definition_id: None,
            task_run_id: None,
            task_definition_id: None,
            role_id: None,
            expansion_terms: vec![],
            valid_at_epoch_millis: None,
        };
        assert!(matches!(
            recall_bank(dir.to_string_lossy().into_owned(), q.clone()),
            Err(FfiError::Memory { .. })
        ));
        assert!(!dir.exists());
        let blank = RecallQuery {
            text: "  ".into(),
            ..q
        };
        assert!(matches!(
            recall_bank(dir.to_string_lossy().into_owned(), blank),
            Err(FfiError::Memory { .. })
        ));
    }
}
