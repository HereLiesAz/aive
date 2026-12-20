//! The habits across the boundary, slice 6 of `docs/RUST-MEMORY-SWITCHOVER.md`: a native `ProcedureStore` and one call per
//! workflow observer event.
//!
//! **The procedure store.** [`NativeProcedureStore`] is `aive_memory::habits::store::SqlProcedureStore` behind a handle: one
//! store per workflow bank, in the SQLite file Kotlin chose (Rust never chooses a location), with the schema Kotlin's
//! `Procedure.sq` defines and the same invariants on every write. Unlike the memory bank (slice 4 has not landed), a procedure
//! bank is a file of its own that nothing in Kotlin shares a connection to, so the Rust-owned store is the whole of it: **a file
//! opened here is not opened by Kotlin's `SqlProcedureStore` at the same time**, the rule slice 4 gives the memory banks.
//! Records cross as the JSON bodies the file stores; one crossing per operation.
//!
//! **The observers.** [`NativeHabitObservers`] holds the four workflow observers (verification, decision, flag, replay) and
//! their once-per-process memory. [`NativeHabitObservers::observe_event`] is one call per workflow event: the run, its
//! definition and the ledger in, the receipts to record, the run's story notes, the executor-habit choices and the ledger's new
//! text out. Rust records nothing itself: the receipts come back as JSON for the host's opt-in sink, so a host with capture off
//! records nothing, as the observers always did. Whether an effect-habit reference can be proposed now is the host's to say, so
//! the call asks back through [`HabitRefProposer`], a foreign trait Kotlin implements; the model-backed caution clerk stays
//! Kotlin and is not asked.
//!
//! Oracles: the Kotlin `SqlProcedureStore`, `InMemoryProcedureStore` and the workflow observers; `NativeCoreParityTest` keeps them equal.

use crate::FfiError;
use aive_core::workflow::readiness::RunStatus;
use aive_memory::habits::observers::model::{Artifact, Definition, Project, Run, Task, TaskRun};
use aive_memory::habits::observers::{
    HabitDecisionObserver, HabitFlagObserver, HabitReplayObserver, LedgerHost, PolicyNote,
    ProcedureVerificationObserver,
};
use aive_memory::habits::redactor::TaskExecutor;
use aive_memory::habits::replay::{HabitFormationSettings, HabitReplayLedger};
use aive_memory::habits::store::{
    ProcedureArtifact, ProcedureDefinition, ProcedureEvidence, ProcedureMutation,
    SqlProcedureStore, StoreError,
};
use aive_memory::habits::trace::ProcedureTrace;
use rusqlite::Connection;
use std::cell::RefCell;
use std::collections::{BTreeMap, HashMap};
use std::path::Path;
use std::rc::Rc;
use std::sync::{Arc, Mutex};
use std::time::Duration;

fn refused(e: impl std::fmt::Display) -> FfiError {
    FfiError::Memory {
        reason: e.to_string(),
    }
}

fn store_error(e: StoreError) -> FfiError {
    match e {
        StoreError::Invalid(reason) => FfiError::ProcedureInvalid { reason },
        StoreError::Corrupt(c) => refused(c),
    }
}

fn json<T: serde::Serialize>(value: &T) -> Result<String, FfiError> {
    serde_json::to_string(value).map_err(refused)
}

fn from_json<T: serde::de::DeserializeOwned>(body: &str) -> Result<T, FfiError> {
    serde_json::from_str(body).map_err(|e| FfiError::ProcedureInvalid {
        reason: e.to_string(),
    })
}

/// What a procedure bank holds (Kotlin `ProcedureSnapshot`), each record as the JSON body the file stores.
#[derive(Clone, Debug, Default, PartialEq, Eq, uniffi::Record)]
pub struct ProcedureSnapshotRecord {
    /// The bank's revision.
    pub revision: i64,
    /// `ProcedureDefinition` bodies.
    pub definitions: Vec<String>,
    /// `ProcedureEvidence` bodies.
    pub evidence: Vec<String>,
    /// `ProcedureTrace` bodies, oldest first.
    pub traces: Vec<String>,
    /// `ProcedureArtifact` bodies.
    pub artifacts: Vec<String>,
}

/// What one commit adds (Kotlin `ProcedureMutation`), as JSON bodies.
#[derive(Clone, Debug, Default, PartialEq, Eq, uniffi::Record)]
pub struct ProcedureMutationRecord {
    /// `ProcedureDefinition` bodies.
    pub definitions: Vec<String>,
    /// `ProcedureEvidence` bodies.
    pub evidence: Vec<String>,
    /// `ProcedureTrace` bodies.
    pub traces: Vec<String>,
    /// `ProcedureArtifact` bodies.
    pub artifacts: Vec<String>,
}

/// How many receipts a bank holds for one named operation.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct OperationCount {
    /// The operation's name.
    pub operation: String,
    /// The receipts stored for it.
    pub receipts: u32,
}

/// The native procedure store of one workflow bank (Kotlin `ProcedureStore`).
#[derive(Debug, uniffi::Object)]
pub struct NativeProcedureStore {
    store: Mutex<SqlProcedureStore>,
}

#[uniffi::export]
impl NativeProcedureStore {
    /// Opens (creating, with the schema, if need be) the bank of `workflow_id` in the SQLite file at `path`. Another process
    /// holding the file's write lock is waited for a few seconds. A blank workflow id is refused.
    #[uniffi::constructor]
    pub fn open(workflow_id: String, path: String) -> Result<Arc<Self>, FfiError> {
        let conn = Connection::open(Path::new(&path)).map_err(refused)?;
        conn.busy_timeout(Duration::from_secs(5)).map_err(refused)?;
        let store = SqlProcedureStore::open(&workflow_id, conn).map_err(store_error)?;
        Ok(Arc::new(Self {
            store: Mutex::new(store),
        }))
    }

    /// The whole bank. A stored row that is invalid, foreign or dangling makes the bank unreadable (an error), never partly trusted.
    pub fn read(&self) -> Result<ProcedureSnapshotRecord, FfiError> {
        let snapshot = self
            .store
            .lock()
            .map_err(refused)?
            .read()
            .map_err(refused)?;
        Ok(ProcedureSnapshotRecord {
            revision: snapshot.revision,
            definitions: snapshot
                .definitions
                .iter()
                .map(json)
                .collect::<Result<_, _>>()?,
            evidence: snapshot
                .evidence
                .iter()
                .map(json)
                .collect::<Result<_, _>>()?,
            traces: snapshot
                .traces
                .iter()
                .map(ProcedureTrace::to_json)
                .collect(),
            artifacts: snapshot
                .artifacts
                .iter()
                .map(json)
                .collect::<Result<_, _>>()?,
        })
    }

    /// Every named operation the bank holds receipts for, with how many, from the index.
    pub fn trace_operations(&self) -> Result<Vec<OperationCount>, FfiError> {
        let counts = self
            .store
            .lock()
            .map_err(refused)?
            .trace_operations()
            .map_err(refused)?;
        Ok(counts
            .into_iter()
            .map(|(operation, n)| OperationCount {
                operation,
                receipts: u32::try_from(n).unwrap_or(u32::MAX),
            })
            .collect())
    }

    /// Every receipt stored for `operation`, oldest first; nothing is capped.
    pub fn traces_for(&self, operation: String) -> Result<Vec<String>, FfiError> {
        Ok(self
            .store
            .lock()
            .map_err(refused)?
            .traces_for(&operation)
            .map_err(refused)?
            .iter()
            .map(ProcedureTrace::to_json)
            .collect())
    }

    /// The artifact with `digest` (its source, checked against its own content), if the bank holds it.
    pub fn artifact(&self, digest: String) -> Result<Option<String>, FfiError> {
        self.store
            .lock()
            .map_err(refused)?
            .artifact(&digest)
            .map_err(refused)?
            .map(|a| json(&a))
            .transpose()
    }

    /// `false` on a revision conflict. An invalid or cross-bank write is [`FfiError::ProcedureInvalid`] and changes nothing.
    pub fn commit(
        &self,
        expected_revision: i64,
        mutation: ProcedureMutationRecord,
    ) -> Result<bool, FfiError> {
        let mutation = ProcedureMutation {
            definitions_to_add: mutation
                .definitions
                .iter()
                .map(|b| from_json::<ProcedureDefinition>(b))
                .collect::<Result<_, _>>()?,
            evidence_to_add: mutation
                .evidence
                .iter()
                .map(|b| from_json::<ProcedureEvidence>(b))
                .collect::<Result<_, _>>()?,
            traces_to_add: mutation
                .traces
                .iter()
                .map(|b| {
                    ProcedureTrace::from_json(b)
                        .map_err(|reason| FfiError::ProcedureInvalid { reason })
                })
                .collect::<Result<_, _>>()?,
            artifacts_to_add: mutation
                .artifacts
                .iter()
                .map(|b| from_json::<ProcedureArtifact>(b))
                .collect::<Result<_, _>>()?,
        };
        self.store
            .lock()
            .map_err(refused)?
            .commit(expected_revision, &mutation)
            .map_err(store_error)
    }
}

// ---------------------------------------------------------------------------------------------------------------------------------
// The observers.
// ---------------------------------------------------------------------------------------------------------------------------------

/// A task run's status (`TaskRunStatus`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ObservedStatus {
    /// `Created`.
    Created,
    /// `Blocked`.
    Blocked,
    /// `Ready`.
    Ready,
    /// `Planning`.
    Planning,
    /// `AwaitingApproval`.
    AwaitingApproval,
    /// `Running`.
    Running,
    /// `Verifying`.
    Verifying,
    /// `Retrying`.
    Retrying,
    /// `Completed`.
    Completed,
    /// `Failed`.
    Failed,
    /// `Escalated`.
    Escalated,
    /// `Cancelled`.
    Cancelled,
}

impl From<ObservedStatus> for RunStatus {
    fn from(s: ObservedStatus) -> Self {
        match s {
            ObservedStatus::Created => Self::Created,
            ObservedStatus::Blocked => Self::Blocked,
            ObservedStatus::Ready => Self::Ready,
            ObservedStatus::Planning => Self::Planning,
            ObservedStatus::AwaitingApproval => Self::AwaitingApproval,
            ObservedStatus::Running => Self::Running,
            ObservedStatus::Verifying => Self::Verifying,
            ObservedStatus::Retrying => Self::Retrying,
            ObservedStatus::Completed => Self::Completed,
            ObservedStatus::Failed => Self::Failed,
            ObservedStatus::Escalated => Self::Escalated,
            ObservedStatus::Cancelled => Self::Cancelled,
        }
    }
}

/// A task's executor (`TaskExecutor`), flat: `kind` names the variant (`RoleAgent`, `GitHubAction`, `Script`, `TestRunner`,
/// `Deployment`, `RepositoryOperation`, `HumanApproval`, `ExternalService`, `NestedWorkflow`) and the fields it reads are set.
/// `placed` is a `Distributed` placement wrapped around it (one level: a placement changes where, never what).
#[derive(Clone, Debug, Default, PartialEq, Eq, uniffi::Record)]
pub struct ObservedExecutor {
    /// The variant's name.
    pub kind: String,
    /// Wrapped in a `Distributed` placement.
    pub placed: bool,
    /// `RoleAgent`.
    pub role_id: Option<String>,
    /// `GitHubAction`.
    pub workflow: Option<String>,
    /// `GitHubAction`.
    pub git_ref: Option<String>,
    /// `GitHubAction`.
    pub context_input: Option<String>,
    /// `GitHubAction`.
    pub inputs: HashMap<String, String>,
    /// `Script`.
    pub language: Option<String>,
    /// `Deployment`.
    pub environment: Option<String>,
    /// `RepositoryOperation`, `ExternalService`.
    pub operation: Option<String>,
    /// `ExternalService`.
    pub service: Option<String>,
    /// `NestedWorkflow`.
    pub workflow_definition_id: Option<String>,
}

/// An artifact of a task run (`ArtifactRef`, what the observers read).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ObservedArtifact {
    /// `kind.name`.
    pub kind: String,
    /// The label.
    pub label: String,
    /// The text content, if it has any.
    pub text_content: Option<String>,
    /// The metadata (provenance, verdict).
    pub metadata: HashMap<String, String>,
}

/// A task of the definition (`TaskDefinition`, what the observers read).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ObservedTask {
    /// The task id.
    pub id: String,
    /// Its name.
    pub name: String,
    /// Its objective.
    pub objective: String,
    /// Its acceptance criteria.
    pub acceptance_criteria: Vec<String>,
    /// The tasks it depends on.
    pub depends_on: Vec<String>,
    /// Whether it holds its output.
    pub hold_output: bool,
    /// `ArtifactKind.Verification in requiredArtifacts`.
    pub requires_verification: bool,
    /// Its executor, if it names one.
    pub executor: Option<ObservedExecutor>,
    /// Its role.
    pub role_id: Option<String>,
    /// `contract?.effects?.anyEffectful() == true`.
    pub effectful: bool,
}

/// A task run (`TaskRun`, what the observers read).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ObservedTaskRun {
    /// The task run id.
    pub id: String,
    /// Its task's id.
    pub task_id: String,
    /// Its status.
    pub status: ObservedStatus,
    /// The attempt.
    pub attempt: i32,
    /// The executor the run used, if it differs from the task's.
    pub executor: Option<ObservedExecutor>,
    /// The role assigned.
    pub assigned_role_id: Option<String>,
    /// The provider assigned.
    pub assigned_provider_id: Option<String>,
    /// `lastFailure != null`.
    pub failed_last: bool,
    /// Prompt tokens, if known.
    pub input_tokens: Option<i64>,
    /// Output tokens, if known.
    pub output_tokens: Option<i64>,
    /// What it produced.
    pub artifacts: Vec<ObservedArtifact>,
}

/// One workflow event: the project, the definition and the run as the observers read them.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ObservedEvent {
    /// The project's id.
    pub project_id: String,
    /// The repository's owner, if it has one.
    pub repository_owner: Option<String>,
    /// The repository's name, if it has one.
    pub repository_name: Option<String>,
    /// The definition's tasks, in order.
    pub tasks: Vec<ObservedTask>,
    /// `payloadRedactionPolicy.redactObjective`.
    pub redact_objective: bool,
    /// `payloadRedactionPolicy.excludedArtifactKinds`, by name.
    pub excluded_artifact_kinds: Vec<String>,
    /// The run's id.
    pub run_id: String,
    /// When the run last changed.
    pub updated_at_epoch_millis: i64,
    /// `objectiveProvenance.isUntrusted()`.
    pub objective_untrusted: bool,
    /// The run's task runs, in its order.
    pub task_runs: Vec<ObservedTaskRun>,
    /// `roleSnapshot`'s role ids.
    pub roles: Vec<String>,
}

/// What the keeper's habit settings say about how a text habit forms (`HabitFormationSettings`).
#[derive(Clone, Copy, Debug, PartialEq, uniffi::Record)]
pub struct ObservedFormation {
    /// At least this many accepted runs of one class.
    pub min_runs: u32,
    /// A skeleton of at least this share of the average output.
    pub min_skeleton_share: f64,
    /// A template is built from the newest this many runs of a class.
    pub runs_per_class: u32,
}

/// One `PolicyDecisionRecorded` the replay observer writes to the run's story.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ObservedPolicyNote {
    /// The workflow run.
    pub workflow_run_id: String,
    /// The task definition.
    pub task_definition_id: String,
    /// `PolicyEffect.Allow` (true) or `Deny`.
    pub allow: bool,
    /// The decision's code.
    pub code: String,
    /// The agent's role.
    pub subject_id: String,
    /// The habit's reference.
    pub resource_id: String,
    /// The reason.
    pub reason: String,
    /// When.
    pub occurred_at_epoch_millis: i64,
}

/// An approved executor habit an agent chose, from a task that has finished.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ObservedHabitChoice {
    /// The run.
    pub run_id: String,
    /// The task.
    pub task_id: String,
    /// The agent's role.
    pub role_id: String,
    /// The habit's reference.
    pub reference: String,
}

/// What one event made the observers do. Receipts are `ProcedureTrace` bodies for the host's opt-in sink.
#[derive(Clone, Debug, Default, PartialEq, Eq, uniffi::Record)]
pub struct HabitObservation {
    /// Verification receipts.
    pub verification: Vec<String>,
    /// Deliberation receipts (a model's decision about a habit).
    pub decision: Vec<String>,
    /// Flag receipts.
    pub flag: Vec<String>,
    /// Receipts the replay observer wrote (a keeper's decline, a replay's verification).
    pub replay: Vec<String>,
    /// The notes for the run's story.
    pub notes: Vec<ObservedPolicyNote>,
    /// Executor-habit choices not yet handed on; each is returned once.
    pub choices: Vec<ObservedHabitChoice>,
    /// The ledger's text after the event, when it changed (the host persists it).
    pub ledger: Option<String>,
    /// The ledger's text when it could not be read: kept by the host, never overwritten unseen.
    pub unreadable_ledger: Option<String>,
}

/// Asks the host whether an effect-habit reference names a habit that can be proposed now (formed, with three approved uses
/// since its last decline). Kotlin implements it over `MemoryRuntimeBridge.habitRefProposer`.
#[uniffi::export(with_foreign)]
pub trait HabitRefProposer: Send + Sync {
    /// Whether `reference` can be proposed now.
    fn proposable(&self, reference: String) -> bool;
}

fn executor_of(e: &ObservedExecutor) -> Result<TaskExecutor, FfiError> {
    let need = |field: &Option<String>, what: &str| {
        field
            .clone()
            .ok_or_else(|| refused(format!("a {} executor needs {what}", e.kind)))
    };
    let inner = match e.kind.as_str() {
        "RoleAgent" => TaskExecutor::RoleAgent {
            role_id: need(&e.role_id, "a role id")?,
        },
        "GitHubAction" => TaskExecutor::GitHubAction {
            workflow: need(&e.workflow, "a workflow")?,
            git_ref: e.git_ref.clone(),
            context_input: e.context_input.clone(),
            inputs: e
                .inputs
                .iter()
                .map(|(k, v)| (k.clone(), v.clone()))
                .collect::<BTreeMap<_, _>>(),
        },
        "Script" => TaskExecutor::Script {
            language: need(&e.language, "a language")?,
        },
        "TestRunner" => TaskExecutor::TestRunner,
        "Deployment" => TaskExecutor::Deployment {
            environment: need(&e.environment, "an environment")?,
        },
        "RepositoryOperation" => TaskExecutor::RepositoryOperation {
            operation: need(&e.operation, "an operation")?,
        },
        "HumanApproval" => TaskExecutor::HumanApproval,
        "ExternalService" => TaskExecutor::ExternalService {
            service: need(&e.service, "a service")?,
            operation: e.operation.clone(),
        },
        "NestedWorkflow" => TaskExecutor::NestedWorkflow {
            workflow_definition_id: need(&e.workflow_definition_id, "a workflow definition id")?,
        },
        other => return Err(refused(format!("no executor kind {other:?}"))),
    };
    Ok(if e.placed {
        TaskExecutor::Distributed {
            delegate: Box::new(inner),
        }
    } else {
        inner
    })
}

fn optional_executor(e: &Option<ObservedExecutor>) -> Result<Option<TaskExecutor>, FfiError> {
    e.as_ref().map(executor_of).transpose()
}

fn artifact_of(a: &ObservedArtifact) -> Artifact {
    Artifact {
        kind: a.kind.clone(),
        label: a.label.clone(),
        text_content: a.text_content.clone(),
        metadata: a
            .metadata
            .iter()
            .map(|(k, v)| (k.clone(), v.clone()))
            .collect(),
    }
}

fn model_of(event: &ObservedEvent) -> Result<(Project, Definition, Run), FfiError> {
    let project = Project {
        id: event.project_id.clone(),
        repository: event
            .repository_owner
            .clone()
            .zip(event.repository_name.clone()),
    };
    let tasks = event
        .tasks
        .iter()
        .map(|t| {
            Ok(Task {
                id: t.id.clone(),
                name: t.name.clone(),
                objective: t.objective.clone(),
                acceptance_criteria: t.acceptance_criteria.clone(),
                depends_on: t.depends_on.clone(),
                hold_output: t.hold_output,
                requires_verification: t.requires_verification,
                executor: optional_executor(&t.executor)?,
                role_id: t.role_id.clone(),
                effectful: t.effectful,
            })
        })
        .collect::<Result<Vec<_>, FfiError>>()?;
    let task_runs = event
        .task_runs
        .iter()
        .map(|r| {
            Ok(TaskRun {
                id: r.id.clone(),
                task_id: r.task_id.clone(),
                status: r.status.into(),
                attempt: r.attempt,
                executor: optional_executor(&r.executor)?,
                assigned_role_id: r.assigned_role_id.clone(),
                assigned_provider_id: r.assigned_provider_id.clone(),
                failed_last: r.failed_last,
                input_tokens: r.input_tokens,
                output_tokens: r.output_tokens,
                artifacts: r.artifacts.iter().map(artifact_of).collect(),
            })
        })
        .collect::<Result<Vec<_>, FfiError>>()?;
    Ok((
        project,
        Definition {
            tasks,
            redact_objective: event.redact_objective,
            excluded_artifact_kinds: event.excluded_artifact_kinds.clone(),
        },
        Run {
            id: event.run_id.clone(),
            updated_at_epoch_millis: event.updated_at_epoch_millis,
            objective_untrusted: event.objective_untrusted,
            task_runs,
            roles: event.roles.clone(),
        },
    ))
}

fn note_of(n: PolicyNote) -> ObservedPolicyNote {
    ObservedPolicyNote {
        workflow_run_id: n.workflow_run_id,
        task_definition_id: n.task_definition_id,
        allow: n.allow,
        code: n.code,
        subject_id: n.subject_id,
        resource_id: n.resource_id,
        reason: n.reason,
        occurred_at_epoch_millis: n.occurred_at_epoch_millis,
    }
}

#[derive(Debug, Default)]
struct Observers {
    verification: ProcedureVerificationObserver,
    decision: HabitDecisionObserver,
    flag: HabitFlagObserver,
    replay: HabitReplayObserver,
}

/// The four workflow observers, which each read an outcome once per process.
#[derive(Debug, uniffi::Object)]
pub struct NativeHabitObservers {
    observers: Mutex<Observers>,
}

#[uniffi::export]
impl NativeHabitObservers {
    /// Observers that have read nothing yet.
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self {
            observers: Mutex::new(Observers::default()),
        })
    }

    /// One workflow event through all four observers, in order (verification, decision, flag, replay).
    ///
    /// `ledger` is the replay ledger's stored text (`None` when there is none, which turns replay learning off, as a host
    /// with no ledger does) and `replay_allowed` whether the host's opt-in lets it learn; `formation` is the keeper's setting
    /// for how a text habit forms (the defaults when `None`). The ledger's new text comes back in
    /// [`HabitObservation::ledger`] when the event changed it, for the host to persist.
    pub fn observe_event(
        &self,
        event: ObservedEvent,
        ledger: Option<String>,
        replay_allowed: bool,
        formation: Option<ObservedFormation>,
        proposer: Arc<dyn HabitRefProposer>,
    ) -> Result<HabitObservation, FfiError> {
        let (project, definition, run) = model_of(&event)?;
        let formation = match formation {
            Some(f) => HabitFormationSettings::new(
                f.min_runs as usize,
                f.min_skeleton_share,
                f.runs_per_class as usize,
            )
            .map_err(refused)?,
            None => HabitFormationSettings::default(),
        };
        let mut observers = self.observers.lock().map_err(refused)?;
        let traces = |ts: Vec<ProcedureTrace>| ts.iter().map(ProcedureTrace::to_json).collect();
        let mut out = HabitObservation {
            verification: traces(observers.verification.observe(&project, &definition, &run)),
            decision: traces(observers.decision.observe(&project, &definition, &run)),
            flag: traces(observers.flag.observe(&project, &definition, &run, None)),
            ..HabitObservation::default()
        };
        if let Some(text) = ledger {
            let saved: Rc<RefCell<Option<String>>> = Rc::new(RefCell::new(None));
            let unreadable: Rc<RefCell<Option<String>>> = Rc::new(RefCell::new(None));
            let (on_save, on_unreadable) = (saved.clone(), unreadable.clone());
            let mut ledger = HabitReplayLedger::open(
                Some(&text),
                move |raw| *on_unreadable.borrow_mut() = Some(raw.to_string()),
                move |encoded| {
                    *on_save.borrow_mut() = Some(encoded.to_string());
                    Ok(())
                },
                move || formation,
            );
            let proposable = move |reference: &str| proposer.proposable(reference.to_string());
            let mut host = LedgerHost {
                ledger: &mut ledger,
                allowed: replay_allowed,
                proposable: &proposable,
                traces: Vec::new(),
                notes: Vec::new(),
            };
            observers
                .replay
                .observe(&mut host, &project, &definition, &run);
            let (recorded, notes) = (host.traces, host.notes);
            out.replay = traces(recorded);
            out.notes = notes.into_iter().map(note_of).collect();
            out.choices = observers
                .replay
                .take_choices()
                .into_iter()
                .map(|c| ObservedHabitChoice {
                    run_id: c.run_id,
                    task_id: c.task_id,
                    role_id: c.role_id,
                    reference: c.reference,
                })
                .collect();
            out.ledger = saved.borrow().clone();
            out.unreadable_ledger = unreadable.borrow().clone();
        }
        Ok(out)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use aive_memory::habits::store::{
        EpisodeId, InMemoryProcedureStore, ProcedureEvidenceOutcome, ProcedureKind,
        ProcedureParameter, ProcedureReference, ProcedureSideEffect, ProcedureStep,
    };
    use aive_memory::habits::trace::{
        ProcedureParameterType, ProcedureTraceOutcome, ProcedureTracePhase,
    };

    fn definition(workflow: &str, version: u32) -> ProcedureDefinition {
        ProcedureDefinition {
            reference: ProcedureReference {
                workflow_id: workflow.into(),
                name: "android.verify-build".into(),
                version,
            },
            kind: ProcedureKind::Reflex,
            summary: "Verify an Android build".into(),
            content_digest: format!("sha256:{}", "a".repeat(64)),
            source_episode_ids: vec![EpisodeId {
                value: "episode-1".into(),
            }],
            parameters: vec![ProcedureParameter {
                name: "module".into(),
                kind: ProcedureParameterType::Identifier,
                required: true,
                max_length: 256,
            }],
            steps: vec![ProcedureStep {
                id: "build".into(),
                executor_kind: "TestRunner".into(),
                operation_id: "gradle-test".into(),
                side_effect: ProcedureSideEffect::ReadOnly,
                parameter_bindings: [("module".to_string(), "module".to_string())].into(),
                depends_on: vec![],
            }],
            preconditions: vec![],
            verification_checks: vec!["test-exit-zero".into()],
            created_at_epoch_millis: 42,
        }
    }

    fn evidence(definition: &ProcedureDefinition, id: &str) -> ProcedureEvidence {
        ProcedureEvidence {
            id: id.into(),
            procedure: definition.reference.clone(),
            source_episode_id: EpisodeId {
                value: "episode-1".into(),
            },
            task_run_id: "run-1".into(),
            receipt_id: id.into(),
            outcome: ProcedureEvidenceOutcome::Verified,
            recorded_at_epoch_millis: 43,
        }
    }

    fn receipt(workflow: &str, run: &str, operation: &str, at: i64) -> ProcedureTrace {
        let mut t = ProcedureTrace::new(
            workflow,
            "project",
            &format!("tr-{run}"),
            "build",
            ProcedureTracePhase::Reconcile,
            "GitHubAction",
            ProcedureTraceOutcome::Completed,
            at,
        );
        t.operation = Some(operation.into());
        t
    }

    fn mutation(
        definitions: &[&ProcedureDefinition],
        evidence: &[&ProcedureEvidence],
        traces: &[&ProcedureTrace],
    ) -> ProcedureMutationRecord {
        ProcedureMutationRecord {
            definitions: definitions.iter().map(|d| json(*d).unwrap()).collect(),
            evidence: evidence.iter().map(|e| json(*e).unwrap()).collect(),
            traces: traces.iter().map(|t| t.to_json()).collect(),
            artifacts: Vec::new(),
        }
    }

    #[test]
    fn the_native_store_keeps_what_the_in_memory_store_keeps_and_refuses_what_it_refuses() {
        let dir = tempfile::tempdir().unwrap();
        let file = dir
            .path()
            .join("procedures.db")
            .to_string_lossy()
            .into_owned();
        let native = NativeProcedureStore::open("root".into(), file.clone()).unwrap();
        let mut oracle = InMemoryProcedureStore::new("root", Default::default()).unwrap();
        let (def, trace_a, trace_b) = (
            definition("root", 1),
            receipt("root", "a", "github-action:ci.yml", 10),
            receipt("root", "b", "github-action:ci.yml", 20),
        );
        let ev = evidence(&def, "ev-1");
        let first = ProcedureMutation {
            definitions_to_add: vec![def.clone()],
            evidence_to_add: vec![ev.clone()],
            traces_to_add: vec![trace_a.clone()],
            artifacts_to_add: vec![],
        };
        assert!(oracle.commit(0, &first).unwrap());
        assert!(native
            .commit(0, mutation(&[&def], &[&ev], &[&trace_a]))
            .unwrap());
        // A stale revision is a conflict, not an error, and changes nothing.
        assert!(!native.commit(0, mutation(&[], &[], &[&trace_b])).unwrap());
        let second = ProcedureMutation {
            traces_to_add: vec![trace_b.clone()],
            ..Default::default()
        };
        assert!(oracle.commit(1, &second).unwrap());
        assert!(native.commit(1, mutation(&[], &[], &[&trace_b])).unwrap());

        let snapshot = native.read().unwrap();
        let want = oracle.read();
        assert_eq!(snapshot.revision, want.revision);
        assert_eq!(snapshot.definitions, vec![json(&def).unwrap()]);
        assert_eq!(snapshot.evidence, vec![json(&ev).unwrap()]);
        assert_eq!(
            snapshot.traces,
            want.traces
                .iter()
                .map(ProcedureTrace::to_json)
                .collect::<Vec<_>>()
        );
        assert_eq!(
            native.trace_operations().unwrap(),
            vec![OperationCount {
                operation: "github-action:ci.yml".into(),
                receipts: 2
            }]
        );
        assert_eq!(
            native.traces_for("github-action:ci.yml".into()).unwrap(),
            vec![trace_a.to_json(), trace_b.to_json()]
        );
        assert!(native.traces_for("nothing".into()).unwrap().is_empty());

        // What the in-memory store refuses, the native store refuses: another workflow's procedure, a repeated version, a receipt
        // twice, evidence for a procedure the bank does not hold, a receipt that is not valid.
        let foreign = definition("other", 1);
        let repeated = definition("root", 1);
        let dangling = evidence(&definition("root", 7), "ev-2");
        for bad in [
            mutation(&[&foreign], &[], &[]),
            mutation(&[&repeated], &[], &[]),
            mutation(&[], &[], &[&trace_a]),
            mutation(&[], &[&dangling], &[]),
            ProcedureMutationRecord {
                traces: vec!["{\"not\": \"a receipt\"}".into()],
                ..Default::default()
            },
            ProcedureMutationRecord::default(),
        ] {
            assert!(
                matches!(
                    native.commit(2, bad),
                    Err(FfiError::ProcedureInvalid { .. })
                ),
                "an invalid write was accepted"
            );
        }
        assert_eq!(
            native.read().unwrap().revision,
            2,
            "a refused write changed the bank"
        );

        // It is a file: reopened, the bank is what was committed.
        drop(native);
        let again = NativeProcedureStore::open("root".into(), file).unwrap();
        assert_eq!(again.read().unwrap(), snapshot);
        assert!(matches!(
            NativeProcedureStore::open(
                "  ".into(),
                dir.path().join("b.db").to_string_lossy().into_owned()
            ),
            Err(FfiError::ProcedureInvalid { .. })
        ));
    }

    struct Proposes(Vec<&'static str>);

    impl HabitRefProposer for Proposes {
        fn proposable(&self, reference: String) -> bool {
            self.0.contains(&reference.as_str())
        }
    }

    fn approval_event(status: ObservedStatus, attempt: i32) -> ObservedEvent {
        ObservedEvent {
            project_id: "project".into(),
            repository_owner: Some("owner".into()),
            repository_name: Some("name".into()),
            tasks: vec![ObservedTask {
                id: "gate".into(),
                name: "Approve: Habit: github-action:ci.yml".into(),
                objective: "Approve the habit".into(),
                acceptance_criteria: vec![],
                depends_on: vec![],
                hold_output: false,
                requires_verification: false,
                executor: Some(ObservedExecutor {
                    kind: "HumanApproval".into(),
                    ..Default::default()
                }),
                role_id: None,
                effectful: false,
            }],
            redact_objective: false,
            excluded_artifact_kinds: vec![],
            run_id: "run-1".into(),
            updated_at_epoch_millis: 5_000,
            objective_untrusted: false,
            task_runs: vec![ObservedTaskRun {
                id: "tr-gate".into(),
                task_id: "gate".into(),
                status,
                attempt,
                executor: None,
                assigned_role_id: None,
                assigned_provider_id: None,
                failed_last: false,
                input_tokens: None,
                output_tokens: None,
                artifacts: vec![],
            }],
            roles: vec![],
        }
    }

    #[test]
    fn a_keepers_decline_is_one_receipt_once_and_an_approval_changes_the_ledger() {
        let observers = NativeHabitObservers::new();
        let none: Arc<dyn HabitRefProposer> = Arc::new(Proposes(vec![]));
        let ledger = Some("{}".to_string());

        // Declined: a decline receipt for the operation, written once however often the event repeats.
        let first = observers
            .observe_event(
                approval_event(ObservedStatus::Failed, 1),
                ledger.clone(),
                true,
                None,
                none.clone(),
            )
            .unwrap();
        assert_eq!(first.replay.len(), 1, "{first:?}");
        let receipt = ProcedureTrace::from_json(&first.replay[0]).unwrap();
        assert_eq!(receipt.operation.as_deref(), Some("github-action:ci.yml"));
        assert_eq!(receipt.workflow_id, "run-1");
        let repeat = observers
            .observe_event(
                approval_event(ObservedStatus::Failed, 1),
                ledger.clone(),
                true,
                None,
                none.clone(),
            )
            .unwrap();
        assert!(repeat.replay.is_empty(), "the decline was written twice");
        // The receipt is the kind the store takes.
        let dir = tempfile::tempdir().unwrap();
        let store = NativeProcedureStore::open(
            "run-1".into(),
            dir.path().join("p.db").to_string_lossy().into_owned(),
        )
        .unwrap();
        assert!(store
            .commit(
                0,
                ProcedureMutationRecord {
                    traces: first.replay.clone(),
                    ..Default::default()
                }
            )
            .unwrap());

        // Approved: the ledger remembers the keeper approved the habit's continued use, and says so in the text it hands back.
        let approved = observers
            .observe_event(
                approval_event(ObservedStatus::Completed, 1),
                ledger.clone(),
                true,
                None,
                none.clone(),
            )
            .unwrap();
        let text = approved.ledger.expect("approving changes the ledger");
        assert!(text.contains("github-action:ci.yml"), "{text}");
        assert!(approved.replay.is_empty() && approved.unreadable_ledger.is_none());

        // Replay learning is off without a ledger, with the host's opt-in off, and for a ledger that cannot be read (kept, not overwritten).
        let fresh = NativeHabitObservers::new();
        assert_eq!(
            fresh
                .observe_event(
                    approval_event(ObservedStatus::Failed, 1),
                    None,
                    true,
                    None,
                    none.clone()
                )
                .unwrap(),
            HabitObservation::default()
        );
        assert!(fresh
            .observe_event(
                approval_event(ObservedStatus::Failed, 1),
                ledger,
                false,
                None,
                none.clone()
            )
            .unwrap()
            .replay
            .is_empty());
        let unreadable = fresh
            .observe_event(
                approval_event(ObservedStatus::Failed, 1),
                Some("{not json".into()),
                true,
                None,
                none,
            )
            .unwrap();
        assert_eq!(unreadable.unreadable_ledger.as_deref(), Some("{not json"));
    }

    #[test]
    fn an_executor_the_boundary_cannot_build_is_refused() {
        let observers = NativeHabitObservers::new();
        let mut event = approval_event(ObservedStatus::Failed, 1);
        event.tasks[0].executor = Some(ObservedExecutor {
            kind: "Teleporter".into(),
            ..Default::default()
        });
        let none: Arc<dyn HabitRefProposer> = Arc::new(Proposes(vec![]));
        assert!(matches!(
            observers.observe_event(event.clone(), None, true, None, none.clone()),
            Err(FfiError::Memory { .. })
        ));
        event.tasks[0].executor = Some(ObservedExecutor {
            kind: "RoleAgent".into(),
            ..Default::default()
        });
        assert!(matches!(
            observers.observe_event(event, None, true, None, none),
            Err(FfiError::Memory { .. })
        ));
    }
}
