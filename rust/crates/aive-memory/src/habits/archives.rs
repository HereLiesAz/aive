//! A single workflow's explicit procedure export and import (`ProcedureArchives.kt`). Import is an explicit
//! keeper operation, never an MCP side effect. Referential, cryptographic and lineage provenance checks
//! happen before any storage mutation; an import adds what it carries beside what the bank holds and
//! removes or replaces nothing.

use super::invalid::Invalid;
use super::replay::sha256_hex;
use super::store::{
    validate_snapshot, EpisodeId, ProcedureEvidence, ProcedureMutation, ProcedureReference,
    ProcedureSnapshot,
};
use super::trace::ProcedureTrace;
use crate::text::{char_count, take_chars};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashSet};

const MAX_ARCHIVE_CHARS: usize = 4_000_000;

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct ProcedureArchive {
    #[serde(default = "one")]
    format_version: i32,
    workflow_id: String,
    snapshot: ProcedureSnapshot,
}

fn one() -> i32 {
    1
}

/// The archive text of `snapshot`, for `workflow_id`'s own records only.
pub fn export(workflow_id: &str, snapshot: &ProcedureSnapshot) -> Result<String, Invalid> {
    if !snapshot
        .definitions
        .iter()
        .all(|d| d.reference.workflow_id == workflow_id)
        || !snapshot.traces.iter().all(|t| t.workflow_id == workflow_id)
        || !snapshot
            .artifacts
            .iter()
            .all(|a| a.workflow_id == workflow_id)
    {
        return Err(Invalid::Foreign("An archive holds one workflow's records"));
    }
    Ok(serde_json::to_string(&ProcedureArchive {
        format_version: 1,
        workflow_id: workflow_id.into(),
        snapshot: snapshot.clone(),
    })?)
}

/// Reads an archive for `destination_workflow_id`, refusing anything that is not exactly what it says it is.
pub fn decode(
    serialized: &str,
    destination_workflow_id: &str,
    available_source_episodes: &HashSet<String>,
) -> Result<ProcedureSnapshot, Invalid> {
    if char_count(serialized) > MAX_ARCHIVE_CHARS {
        return Err(Invalid::Value("Procedure archive exceeds size limit"));
    }
    let archive: ProcedureArchive = serde_json::from_str(serialized)?;
    if archive.format_version != 1 {
        return Err(Invalid::Value("Unsupported procedural memory archive"));
    }
    if archive.workflow_id != destination_workflow_id {
        return Err(Invalid::Foreign(
            "Cross-workflow procedure import is not permitted",
        ));
    }
    let imported = archive.snapshot;
    // Duplicate identities, referential integrity and workflow isolation.
    validate_snapshot(destination_workflow_id, &imported)?;
    for a in &imported.artifacts {
        a.verify()?;
    }
    if !imported.definitions.iter().all(|d| {
        d.source_episode_ids
            .iter()
            .all(|e| available_source_episodes.contains(&e.value))
    }) {
        return Err(Invalid::Missing(
            "Imported procedure cites a missing or non-lineage episode",
        ));
    }
    if !imported
        .evidence
        .iter()
        .all(|e| available_source_episodes.contains(&e.source_episode_id.value))
    {
        return Err(Invalid::Missing(
            "Imported procedure evidence cites a missing episode",
        ));
    }
    let digests: HashSet<&str> = imported
        .artifacts
        .iter()
        .map(|a| a.digest.as_str())
        .collect();
    if !imported
        .definitions
        .iter()
        .all(|d| digests.contains(d.content_digest.as_str()))
    {
        return Err(Invalid::Missing(
            "Every imported procedure requires its original content-addressed source",
        ));
    }
    Ok(imported)
}

/// `prefix` and `id`, in at most `max` characters. An id too long to keep whole keeps its start and gets a digest of
/// all of it, so the prefix always stands and two long ids never become one.
fn prefixed(prefix: &str, id: &str, max: usize) -> String {
    let whole = format!("{prefix}{id}");
    if char_count(&whole) <= max {
        return whole;
    }
    let digest = sha256_hex(id.as_bytes());
    let tail = &digest[..16];
    format!("{}-{tail}", take_chars(&whole, max - 17))
}

/// What importing `incoming` deposits into `held`: EVERY procedure version, evidence record and receipt it
/// carries, as new records beside what the bank holds, under ids made new by `prefix` (a procedure's name,
/// an evidence id, receipt and task run, a trace's task run), so the same document imported twice is held twice and
/// weighs that way. Nothing held is replaced or removed. The one exception is a source (artifact): it is
/// addressed by the SHA-256 of its own bytes, so a source the bank already holds byte for byte is the same
/// record and is not repeated.
pub fn added_with(
    incoming: &ProcedureSnapshot,
    prefix: &str,
    held: &ProcedureSnapshot,
) -> ProcedureMutation {
    let renamed = |r: &ProcedureReference| ProcedureReference {
        workflow_id: r.workflow_id.clone(),
        name: prefixed(prefix, &r.name, 128),
        version: r.version,
    };
    let refs: Vec<(ProcedureReference, ProcedureReference)> = incoming
        .definitions
        .iter()
        .map(|d| (d.reference.clone(), renamed(&d.reference)))
        .collect();
    let find = |r: &ProcedureReference| {
        refs.iter()
            .find(|(old, _)| old == r)
            .map(|(_, new)| new.clone())
    };
    let mut receipts: BTreeMap<String, ProcedureTrace> = BTreeMap::new();
    let mut order: Vec<String> = Vec::new();
    for t in &incoming.traces {
        let key = t.receipt_key();
        let mut copy = t.clone();
        copy.task_run_id = prefixed(prefix, &t.task_run_id, 256);
        if receipts.insert(key.clone(), copy).is_none() {
            order.push(key);
        }
    }
    let held_digests: HashSet<&str> = held.artifacts.iter().map(|a| a.digest.as_str()).collect();
    ProcedureMutation {
        definitions_to_add: incoming
            .definitions
            .iter()
            .map(|d| {
                let mut copy = d.clone();
                copy.reference = find(&d.reference).expect("a definition's own reference");
                copy
            })
            .collect(),
        evidence_to_add: incoming
            .evidence
            .iter()
            .filter_map(|e| {
                let procedure = find(&e.procedure)?;
                Some(ProcedureEvidence {
                    id: prefixed(prefix, &e.id, 128),
                    procedure,
                    receipt_id: receipts
                        .get(&e.receipt_id)
                        .map_or_else(|| e.receipt_id.clone(), ProcedureTrace::receipt_key),
                    source_episode_id: EpisodeId {
                        value: e.source_episode_id.value.clone(),
                    },
                    task_run_id: prefixed(prefix, &e.task_run_id, 256),
                    outcome: e.outcome,
                    recorded_at_epoch_millis: e.recorded_at_epoch_millis,
                })
            })
            .collect(),
        traces_to_add: order.iter().map(|k| receipts[k].clone()).collect(),
        artifacts_to_add: incoming
            .artifacts
            .iter()
            .filter(|a| !held_digests.contains(a.digest.as_str()))
            .cloned()
            .collect(),
    }
}

#[cfg(test)]
mod tests;
