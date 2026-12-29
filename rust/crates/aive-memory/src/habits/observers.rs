//! The workflow observers that turn a run into habit receipts (`workflow/ProcedureVerification.kt`,
//! `ProcedureVerificationObserver.kt`, `HabitDecisionObserver.kt`, `HabitFlagObserver.kt` and
//! `HabitReplayObserver.kt`). Each reads a run and its definition, runs nothing and never affects the run.
//!
//! Kotlin's `Project`, `WorkflowDefinition` and `WorkflowRun` are objects the host owns; what these read
//! of them is the plain data in [`model`]. Task statuses are `aive_core::workflow::readiness::RunStatus`;
//! the dependency rule (`releasedDependencies`), the context-taint rule (`taintInputs`,
//! `isUntrustedContext`) and the reviewer's verdict (`ArtifactVerdicts`) are written here as they read in
//! Kotlin. The observers are pure: a receipt is returned (or handed to a [`ReplayHost`]) for the host to
//! record through its opt-in sink, so a host with capture off records nothing.

pub use super::cues::HabitChoice;
use super::cues::Recent;
use super::decisions;
use super::kotlin::{lines, KotlinStr};
use super::ledger::{HabitReplayLedger, LedgerError};
use super::offers::cues_of;
use super::redactor::{self, TaskExecutor};
use super::replay::{
    invoke_command, ReplayContextItem, ReplayInputs, ReplaySourceRun, ReplayStatus,
};
use super::trace::*;
use aive_core::workflow::readiness::RunStatus;
use std::collections::{BTreeMap, HashSet};

/// How many outcomes a receipt-writing observer remembers having reported. One forgotten and read again makes the same
/// receipt, which the store holds once.
const MAX_REMEMBERED: usize = 4096;

pub mod model {
    use super::*;

    /// `CONTEXT_PROVENANCE_METADATA_KEY`.
    pub const PROVENANCE_KEY: &str = "aive.provenance";
    /// `CONTEXT_UNTRUSTED_INPUT_METADATA_KEY`.
    pub const UNTRUSTED_INPUT_KEY: &str = "aive.provenance.untrustedInput";
    /// `ARTIFACT_VERDICT_METADATA`.
    pub const VERDICT_KEY: &str = "verdict";
    /// `HabitReplayAgentProvider.ID`.
    pub const REPLAY_PROVIDER_ID: &str = "habit-replay";
    /// `HabitReplayAgentProvider.META_HABIT_ID`.
    pub const REPLAY_HABIT_ID_KEY: &str = "habit.replay.id";

    /// What of a `Project` the observers read.
    #[derive(Debug, Clone, PartialEq, Eq)]
    pub struct Project {
        pub id: String,
        /// `repository`, as `(owner, name)`.
        pub repository: Option<(String, String)>,
    }

    /// What of an `ArtifactRef` they read.
    #[derive(Debug, Clone, PartialEq, Eq, Default)]
    pub struct Artifact {
        /// `kind.name`.
        pub kind: String,
        pub label: String,
        pub text_content: Option<String>,
        pub metadata: BTreeMap<String, String>,
    }

    impl Artifact {
        /// `ContextProvenance.isUntrusted` of the label: external or unknown (a missing or unrecognised label is unknown).
        pub fn provenance_untrusted(&self) -> bool {
            !matches!(
                self.metadata.get(PROVENANCE_KEY).map(String::as_str),
                Some("KeeperWritten" | "AgentArtifact" | "RepositoryContent")
            )
        }

        /// `ArtifactRef.isUntrustedContext`: external or unknown content, or content made from it.
        pub fn is_untrusted_context(&self) -> bool {
            self.provenance_untrusted()
                || self.metadata.get(UNTRUSTED_INPUT_KEY).map(String::as_str) == Some("true")
        }
    }

    /// What of a `TaskDefinition` they read.
    #[derive(Debug, Clone, PartialEq, Eq)]
    pub struct Task {
        pub id: String,
        pub name: String,
        pub objective: String,
        pub acceptance_criteria: Vec<String>,
        pub depends_on: Vec<String>,
        pub hold_output: bool,
        /// `ArtifactKind.Verification in requiredArtifacts`.
        pub requires_verification: bool,
        pub executor: Option<TaskExecutor>,
        pub role_id: Option<String>,
        /// `contract?.effects?.anyEffectful() == true`.
        pub effectful: bool,
    }

    /// What of a `WorkflowDefinition` they read.
    #[derive(Debug, Clone, PartialEq, Eq, Default)]
    pub struct Definition {
        pub tasks: Vec<Task>,
        /// `payloadRedactionPolicy.redactObjective`.
        pub redact_objective: bool,
        /// `payloadRedactionPolicy.excludedArtifactKinds`, by `name`.
        pub excluded_artifact_kinds: Vec<String>,
    }

    /// What of a `TaskRun` they read.
    #[derive(Debug, Clone, PartialEq, Eq)]
    pub struct TaskRun {
        pub id: String,
        pub task_id: String,
        pub status: RunStatus,
        pub attempt: i32,
        pub executor: Option<TaskExecutor>,
        pub assigned_role_id: Option<String>,
        pub assigned_provider_id: Option<String>,
        /// `lastFailure != null`.
        pub failed_last: bool,
        pub input_tokens: Option<i64>,
        pub output_tokens: Option<i64>,
        pub artifacts: Vec<Artifact>,
    }

    /// What of a `WorkflowRun` they read; `task_runs` keeps the run's order.
    #[derive(Debug, Clone, PartialEq, Eq)]
    pub struct Run {
        pub id: String,
        pub updated_at_epoch_millis: i64,
        /// `objectiveProvenance.isUntrusted()`.
        pub objective_untrusted: bool,
        pub task_runs: Vec<TaskRun>,
        /// `roleSnapshot`'s role ids.
        pub roles: Vec<String>,
    }

    impl Run {
        pub fn task_run(&self, task_id: &str) -> Option<&TaskRun> {
            self.task_runs.iter().find(|t| t.task_id == task_id)
        }
    }

    impl Definition {
        /// `releasedDependencies`: what `task` depends on, minus the tasks holding their output.
        pub fn released_dependencies(&self, task: &Task) -> Vec<String> {
            let held: HashSet<&str> = self
                .tasks
                .iter()
                .filter(|t| t.hold_output)
                .map(|t| t.id.as_str())
                .collect();
            task.depends_on
                .iter()
                .filter(|d| !held.contains(d.as_str()))
                .cloned()
                .collect()
        }

        /// `taintInputs(run, task).any { it.isUntrustedContext() }`: the run's objective when the keeper did not
        /// write it, and the artifacts of the task's released dependencies.
        pub fn taint_untrusted(&self, run: &Run, task: &Task) -> bool {
            run.objective_untrusted
                || self
                    .released_dependencies(task)
                    .iter()
                    .filter_map(|d| run.task_run(d))
                    .flat_map(|r| r.artifacts.iter())
                    .any(Artifact::is_untrusted_context)
        }
    }
}

use model::*;

/// `TaskExecutor.isSystemExecutor`.
pub fn is_system_executor(executor: &TaskExecutor) -> bool {
    !matches!(
        executor,
        TaskExecutor::RoleAgent { .. } | TaskExecutor::HumanApproval
    )
}

fn is_role_agent(executor: Option<&TaskExecutor>) -> bool {
    matches!(executor, Some(TaskExecutor::RoleAgent { .. }))
}

/// `ArtifactVerdict`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ArtifactVerdict {
    Approve,
    Revise,
    Reject,
}

impl ArtifactVerdict {
    /// True when the work must not move on.
    pub fn blocks(self) -> bool {
        self != Self::Approve
    }
}

/// `ArtifactVerdicts`.
pub mod verdicts {
    use super::*;

    pub fn parse(word: &str) -> Option<ArtifactVerdict> {
        match word.ktrim().to_lowercase().as_str() {
            "approve" | "approved" | "pass" | "passed" => Some(ArtifactVerdict::Approve),
            "revise" | "revision" => Some(ArtifactVerdict::Revise),
            "reject" | "rejected" | "fail" | "failed" => Some(ArtifactVerdict::Reject),
            _ => None,
        }
    }

    /// The verdict a Verification or Review artifact states: the `verdict` metadata value, else a first
    /// non-blank line of the form `VERDICT: reject`. None when the artifact is another kind or states none.
    pub fn of(artifact: &Artifact) -> Option<ArtifactVerdict> {
        if artifact.kind != "Verification" && artifact.kind != "Review" {
            return None;
        }
        if let Some(v) = artifact.metadata.get(VERDICT_KEY).and_then(|w| parse(w)) {
            return Some(v);
        }
        let text = artifact.text_content.as_deref()?;
        let first = lines(text).into_iter().find(|l| !l.kblank())?;
        let re = find!(r"(?i)^\W*verdict\W*[:=]\W*([A-Za-z]+)");
        let caps = re.captures(first)?;
        parse(caps.get(1)?.as_str())
    }
}

/// `ProcedureVerifications.of`: whether a task's work was independently verified, read from the run and
/// nothing else. A task counts as verified only when a different task that depends on it and requires a
/// Verification artifact completed with an approving verdict; a blocking verdict makes it rejected and one
/// rejection outweighs any approval; no verdict, or no review, leaves it unknown.
pub fn verification_of(
    definition: &Definition,
    run: &Run,
    task_id: &str,
) -> ProcedureTraceVerification {
    let mut approved = false;
    for reviewer in &definition.tasks {
        if !reviewer.depends_on.iter().any(|d| d == task_id) || !reviewer.requires_verification {
            continue;
        }
        let Some(reviewer_run) = run.task_run(&reviewer.id) else {
            continue;
        };
        let found: Vec<ArtifactVerdict> = reviewer_run
            .artifacts
            .iter()
            .filter_map(verdicts::of)
            .collect();
        if found.iter().any(|v| v.blocks()) {
            return ProcedureTraceVerification::Rejected;
        }
        if reviewer_run.status == RunStatus::Completed && found.contains(&ArtifactVerdict::Approve)
        {
            approved = true;
        }
    }
    if approved {
        ProcedureTraceVerification::Verified
    } else {
        ProcedureTraceVerification::Unknown
    }
}

fn environment_of(project: &Project) -> Option<String> {
    redactor::environment_of(
        project
            .repository
            .as_ref()
            .map(|(o, n)| (o.as_str(), n.as_str())),
    )
}

/// `ProcedureVerificationObserver`: writes a verification receipt when a reviewing task approves or turns
/// back a system executor's completed work. Each outcome is reported once.
#[derive(Debug, Default)]
pub struct ProcedureVerificationObserver {
    reported: Recent,
}

impl ProcedureVerificationObserver {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn observe(
        &mut self,
        project: &Project,
        definition: &Definition,
        run: &Run,
    ) -> Vec<ProcedureTrace> {
        let mut out = Vec::new();
        for task in &definition.tasks {
            let Some(task_run) = run.task_run(&task.id) else {
                continue;
            };
            let Some(executor) = task_run.executor.as_ref().or(task.executor.as_ref()) else {
                continue;
            };
            if !is_system_executor(executor) || task_run.status != RunStatus::Completed {
                continue;
            }
            let verification = verification_of(definition, run, &task.id);
            if verification == ProcedureTraceVerification::Unknown {
                continue;
            }
            let key = format!(
                "{}:{}:{}:{}",
                run.id,
                task_run.id,
                task_run.attempt,
                verification.name()
            );
            if !self.reported.first_time(key, MAX_REMEMBERED) {
                continue;
            }
            // `ProcedureTraceRedactor.captureVerification`: the execution's operation and slots are repeated so
            // the receipt can be read alone.
            let mut trace = ProcedureTrace::new(
                &run.id,
                &project.id,
                &task_run.id,
                &task.id,
                ProcedureTracePhase::Verification,
                &redactor::kind_of(executor),
                ProcedureTraceOutcome::Completed,
                run.updated_at_epoch_millis,
            );
            trace.attempt = task_run.attempt;
            trace.operation = redactor::operation_of(executor);
            trace.slots = redactor::slots_of(executor);
            trace.environment = environment_of(project);
            trace.verification = verification;
            out.push(trace);
        }
        out
    }
}

/// Everything the task run wrote.
fn text_of(task_run: &TaskRun) -> String {
    task_run
        .artifacts
        .iter()
        .filter_map(|a| a.text_content.as_deref())
        .collect::<Vec<_>>()
        .join("\n")
}

fn author_of(task_run: &TaskRun, task: &Task) -> String {
    task_run
        .assigned_role_id
        .clone()
        .or_else(|| task.role_id.clone())
        .unwrap_or_else(|| "agent".into())
}

/// `HabitDecisionObserver`: a model's written decision about a habit becomes a Deliberation receipt,
/// authored by the model's role. A task that had untrusted content in front of it records nothing. A decision
/// is recorded at most once per task run and operation.
#[derive(Debug, Default)]
pub struct HabitDecisionObserver {
    reported: Recent,
}

impl HabitDecisionObserver {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn observe(
        &mut self,
        project: &Project,
        definition: &Definition,
        run: &Run,
    ) -> Vec<ProcedureTrace> {
        let mut out = Vec::new();
        for task in &definition.tasks {
            let Some(task_run) = run.task_run(&task.id) else {
                continue;
            };
            if task_run.status != RunStatus::Completed {
                continue;
            }
            if !is_role_agent(task_run.executor.as_ref().or(task.executor.as_ref())) {
                continue;
            }
            let text = text_of(task_run);
            if text.kblank() {
                continue;
            }
            let found = decisions::parse(&text);
            if found.is_empty() {
                continue;
            }
            if definition.taint_untrusted(run, task) {
                continue;
            }
            // What a task fetched itself reaches only its own artifacts, which are labelled at intake.
            if task_run
                .artifacts
                .iter()
                .any(Artifact::is_untrusted_context)
            {
                continue;
            }
            let author = author_of(task_run, task);
            for decision in found {
                let key = format!(
                    "{}:{}:{}:{}",
                    run.id, task_run.id, task_run.attempt, decision.operation
                );
                if !self.reported.first_time(key, MAX_REMEMBERED) {
                    continue;
                }
                let Ok(deliberation) = ProcedureTraceDeliberation::new(
                    decision.outcome,
                    &author,
                    &decision.text,
                    decision.alternative.as_deref(),
                    decision.alternative_operation.as_deref(),
                ) else {
                    continue;
                };
                let mut trace = ProcedureTrace::new(
                    &run.id,
                    &project.id,
                    &task_run.id,
                    &task.id,
                    ProcedureTracePhase::Deliberation,
                    "Deliberation",
                    ProcedureTraceOutcome::Running,
                    run.updated_at_epoch_millis,
                );
                trace.attempt = task_run.attempt;
                trace.operation = Some(decision.operation);
                trace.deliberation = Some(deliberation);
                if trace.validate().is_ok() {
                    out.push(trace);
                }
            }
        }
        out
    }
}

/// `CautionClerk.isCaution`: a model's yes or no on one sentence the recognizer set aside, given the
/// operation. An `Err` is a failed call, which counts as no.
pub type CautionClerk<'a> = &'a dyn Fn(&str, &str) -> Result<bool, ()>;

/// `HabitFlagObserver`: the results window and the use window of `HABITS_AS_MEMORY.md` 5.3. An agent's own
/// cautions about a system executor's work are recorded as a flag on the habit that work belongs to, one
/// receipt per agent task run per habit per source, holding every warning it wrote. An agent that wrote no warning leaves nothing.
#[derive(Debug, Default)]
pub struct HabitFlagObserver {
    reported: Recent,
}

type Scope<'a> = (&'a Project, &'a Definition, &'a Run);

impl HabitFlagObserver {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn observe(
        &mut self,
        project: &Project,
        definition: &Definition,
        run: &Run,
        clerk: Option<CautionClerk<'_>>,
    ) -> Vec<ProcedureTrace> {
        let scope = (project, definition, run);
        let mut out = Vec::new();
        // The results window: an agent that handled a finished executor's results.
        for handler in &definition.tasks {
            let Some(handler_run) = run.task_run(&handler.id) else {
                continue;
            };
            if !is_finished_agent(handler, handler_run) {
                continue;
            }
            let Some(window) = window_of(handler_run) else {
                continue;
            };
            for source_id in definition.released_dependencies(handler) {
                let Some(executor) = finished_system_executor(definition, run, &source_id) else {
                    continue;
                };
                self.record(
                    &mut out,
                    scope,
                    (handler, handler_run),
                    executor,
                    &window,
                    ProcedureFlagSource::Handled,
                    clerk,
                );
            }
        }
        // The use window: an agent that prepared or chose a run, once that run has finished.
        for task in &definition.tasks {
            let Some(executor) = finished_system_executor(definition, run, &task.id) else {
                continue;
            };
            for user_id in definition.released_dependencies(task) {
                let Some(user) = definition.tasks.iter().find(|t| t.id == user_id) else {
                    continue;
                };
                let Some(user_run) = run.task_run(&user_id) else {
                    continue;
                };
                if !is_finished_agent(user, user_run) {
                    continue;
                }
                let Some(window) = window_of(user_run) else {
                    continue;
                };
                self.record(
                    &mut out,
                    scope,
                    (user, user_run),
                    executor,
                    &window,
                    ProcedureFlagSource::Used,
                    clerk,
                );
            }
        }
        out
    }

    #[allow(clippy::too_many_arguments)]
    fn record(
        &mut self,
        out: &mut Vec<ProcedureTrace>,
        (project, definition, run): Scope<'_>,
        (agent, agent_run): (&Task, &TaskRun),
        executor: &TaskExecutor,
        window: &str,
        source: ProcedureFlagSource,
        clerk: Option<CautionClerk<'_>>,
    ) {
        let Some(operation) = redactor::operation_of(executor) else {
            return;
        };
        // A finished run's text does not change, so it is read, and the clerk asked, once.
        let key = format!(
            "{}:{}:{}:{}:{}",
            source.name(),
            run.id,
            agent_run.id,
            agent_run.attempt,
            operation
        );
        if !self.reported.first_time(key, MAX_REMEMBERED) {
            return;
        }
        let cues = cues_of(&operation);
        let mut cautions = super::caution::recognize(window, &cues);
        // The recognizer is conservative on purpose. A clerk, when the app has one, adds to what it kept by
        // labelling the sentences it set aside; it never rewrites or drops one.
        if let Some(label) = clerk {
            cautions.extend(
                super::caution::candidates(window, &cues)
                    .into_iter()
                    .filter(|s| label(s, &operation).unwrap_or(false)),
            );
        }
        if cautions.is_empty() {
            return;
        }
        let tainted = definition.taint_untrusted(run, agent);
        let Ok(flag) = ProcedureTraceFlag::new(
            source,
            &author_of(agent_run, agent),
            &cautions.join(" "),
            tainted,
        ) else {
            return;
        };
        let mut trace = ProcedureTrace::new(
            &run.id,
            &project.id,
            &agent_run.id,
            &agent.id,
            ProcedureTracePhase::Flag,
            &redactor::kind_of(executor),
            ProcedureTraceOutcome::Running,
            run.updated_at_epoch_millis,
        );
        trace.attempt = agent_run.attempt;
        trace.operation = Some(operation);
        trace.flag = Some(flag);
        trace.environment = environment_of(project);
        if trace.validate().is_ok() {
            out.push(trace);
        }
    }
}

fn is_finished_agent(task: &Task, task_run: &TaskRun) -> bool {
    task_run.status == RunStatus::Completed
        && is_role_agent(task_run.executor.as_ref().or(task.executor.as_ref()))
}

fn window_of(task_run: &TaskRun) -> Option<String> {
    Some(text_of(task_run)).filter(|w| !w.kblank())
}

fn finished_system_executor<'a>(
    definition: &'a Definition,
    run: &'a Run,
    id: &str,
) -> Option<&'a TaskExecutor> {
    let source_run = run.task_run(id)?;
    if source_run.status != RunStatus::Completed {
        return None;
    }
    let source_task = definition.tasks.iter().find(|t| t.id == id)?;
    let executor = source_run
        .executor
        .as_ref()
        .or(source_task.executor.as_ref())?;
    is_system_executor(executor).then_some(executor)
}

/// One `PolicyDecisionRecorded` the replay observer writes to the run's story (action `InvokeHabit`,
/// subject `agent`, resource `habit`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PolicyNote {
    pub workflow_run_id: String,
    pub task_definition_id: String,
    /// `PolicyEffect.Allow` (true) or `Deny`.
    pub allow: bool,
    pub code: String,
    pub subject_id: String,
    pub resource_id: String,
    pub reason: String,
    pub occurred_at_epoch_millis: i64,
}

/// What the replay observer reads of, and writes to, the host: the replay ledger and the two sinks.
pub trait ReplayHost {
    /// `ledger() != null && allowed()`.
    fn enabled(&self) -> bool;
    /// Whether `key` was never read before; it is remembered for good, over restarts too, so an old approval seen again
    /// never undoes what the keeper did since.
    fn first_time(&mut self, key: &str) -> bool;
    fn record_source(&mut self, run: ReplaySourceRun);
    fn decline(&mut self, habit_id: &str, reason: &str, at_epoch_millis: i64);
    fn record_miss(&mut self, reference: &str);
    fn approve_continued_use(&mut self, operation: &str);
    /// The text habit with this reference, as whether it is active; None when there is none.
    fn text_habit_active(&self, reference: &str) -> Option<bool>;
    /// Whether an effect-habit reference names a habit that can be proposed now (formed, with three approved
    /// uses since its last decline).
    fn proposable(&mut self, reference: &str) -> bool;
    fn record_trace(&mut self, trace: ProcedureTrace);
    fn append_note(&mut self, note: PolicyNote);
}

/// The real host: a [`HabitReplayLedger`] and what to ask about effect habits. The receipts and notes it is
/// handed are collected for the caller to record. The first ledger call that fails is kept in `failed` and nothing more
/// is read as new, so a caller can undo the pass ([`observe_with_ledger`]).
pub struct LedgerHost<'a> {
    pub ledger: &'a mut HabitReplayLedger,
    pub allowed: bool,
    pub proposable: &'a dyn Fn(&str) -> bool,
    pub traces: Vec<ProcedureTrace>,
    pub notes: Vec<PolicyNote>,
    pub failed: Option<LedgerError>,
}

impl LedgerHost<'_> {
    fn keep(&mut self, done: Result<(), LedgerError>) {
        if let Err(e) = done {
            self.failed.get_or_insert(e);
        }
    }
}

impl std::fmt::Debug for LedgerHost<'_> {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("LedgerHost")
            .field("allowed", &self.allowed)
            .field("traces", &self.traces.len())
            .field("notes", &self.notes.len())
            .finish_non_exhaustive()
    }
}

impl ReplayHost for LedgerHost<'_> {
    fn enabled(&self) -> bool {
        self.allowed
    }
    fn first_time(&mut self, key: &str) -> bool {
        if self.failed.is_some() {
            return false;
        }
        match self.ledger.has_seen(key) {
            Ok(true) => false,
            Ok(false) => {
                let done = self.ledger.mark_seen(key);
                self.keep(done);
                self.failed.is_none()
            }
            Err(e) => {
                self.keep(Err(e));
                false
            }
        }
    }
    fn record_source(&mut self, run: ReplaySourceRun) {
        let done = self.ledger.record_source(run).map(drop);
        self.keep(done);
    }
    fn decline(&mut self, habit_id: &str, reason: &str, at: i64) {
        let done = self.ledger.decline(habit_id, reason, at).map(drop);
        self.keep(done);
    }
    fn record_miss(&mut self, reference: &str) {
        let done = self.ledger.record_miss(reference);
        self.keep(done);
    }
    fn approve_continued_use(&mut self, operation: &str) {
        let done = self.ledger.approve_continued_use(operation);
        self.keep(done);
    }
    fn text_habit_active(&self, reference: &str) -> Option<bool> {
        self.ledger
            .state()
            .habits
            .iter()
            .find(|h| h.reference() == reference)
            .map(|h| h.status == ReplayStatus::Active)
    }
    fn proposable(&mut self, reference: &str) -> bool {
        (self.proposable)(reference)
    }
    fn record_trace(&mut self, trace: ProcedureTrace) {
        self.traces.push(trace);
    }
    fn append_note(&mut self, note: PolicyNote) {
        self.notes.push(note);
    }
}

pub const GATE_PREFIX: &str = "Approve: ";
pub const STEP_PREFIX: &str = "Habit: ";
pub const STEP_N_PREFIX: &str = "Habit step ";

/// `HabitReplayObserver`: teaches and polices habit replay from what a run did. See the Kotlin class for the
/// five things it reads; each outcome is read once, which the ledger remembers. A reference an agent wrote is read once
/// per process: what comes of it waits in memory too.
#[derive(Debug, Clone, Default)]
pub struct HabitReplayObserver {
    replayed: BTreeMap<String, String>,
    chosen: Recent,
    queued: Vec<HabitChoice>,
}

impl HabitReplayObserver {
    pub fn new() -> Self {
        Self::default()
    }

    /// The accepted executor-habit choices not yet handed on; each is returned once.
    pub fn take_choices(&mut self) -> Vec<HabitChoice> {
        std::mem::take(&mut self.queued)
    }

    pub fn observe(
        &mut self,
        host: &mut dyn ReplayHost,
        project: &Project,
        definition: &Definition,
        run: &Run,
    ) {
        if !host.enabled() {
            return;
        }
        for task in &definition.tasks {
            let Some(task_run) = run.task_run(&task.id) else {
                continue;
            };
            let verification = verification_of(definition, run, &task.id);
            let executor = task_run.executor.as_ref().or(task.executor.as_ref());

            // The approval task in front of a habit's step: a person completing it approves that habit's continued use.
            if task.name.starts_with(GATE_PREFIX)
                && matches!(executor, Some(TaskExecutor::HumanApproval))
            {
                let step = &task.name[GATE_PREFIX.len()..];
                let is_step = step.starts_with(STEP_PREFIX) || step.starts_with(STEP_N_PREFIX);
                let operation = substring_after(step, ": ").ktrim().to_string();
                if is_step
                    && task_run.status == RunStatus::Completed
                    && host.first_time(&format!("g:{}:{}", task_run.id, task_run.attempt))
                {
                    host.approve_continued_use(&operation);
                }
                // The keeper declined the habit's approval task: a decline receipt beside the others, never a quarantine.
                if is_step
                    && matches!(
                        task_run.status,
                        RunStatus::Failed | RunStatus::Cancelled | RunStatus::Escalated
                    )
                    && is_operation(&operation)
                    && host.first_time(&format!("d:{}:{}", task_run.id, task_run.attempt))
                {
                    let mut trace = ProcedureTrace::new(
                        &run.id,
                        &project.id,
                        &task_run.id,
                        &task.id,
                        ProcedureTracePhase::Verification,
                        super::formation::KEEPER_DECLINE_KIND,
                        ProcedureTraceOutcome::Completed,
                        run.updated_at_epoch_millis,
                    );
                    trace.attempt = task_run.attempt;
                    trace.operation = Some(operation);
                    trace.verification = ProcedureTraceVerification::Rejected;
                    if trace.validate().is_ok() {
                        host.record_trace(trace);
                    }
                }
                continue;
            }

            // A task a habit proposed: its receipts are the formation's, not ours.
            if task.name.starts_with(STEP_PREFIX) || task.name.starts_with(STEP_N_PREFIX) {
                continue;
            }
            if !is_role_agent(executor) {
                continue;
            }
            let Some(role_id) = task_run
                .assigned_role_id
                .clone()
                .or_else(|| task.role_id.clone())
            else {
                continue;
            };

            let replayed_by_provider =
                task_run.assigned_provider_id.as_deref() == Some(REPLAY_PROVIDER_ID);
            if replayed_by_provider {
                if let Some(habit) = task_run
                    .artifacts
                    .iter()
                    .find_map(|a| a.metadata.get(REPLAY_HABIT_ID_KEY))
                {
                    self.replayed.insert(task_run.id.clone(), habit.clone());
                }
                let bad_status = matches!(
                    task_run.status,
                    RunStatus::Failed | RunStatus::Retrying | RunStatus::Escalated
                );
                if let Some(habit_id) = self.replayed.get(&task_run.id).cloned() {
                    if (verification == ProcedureTraceVerification::Rejected
                        || bad_status
                        || task_run.failed_last)
                        && host.first_time(&format!("q:{}", task_run.id))
                    {
                        self.replayed.remove(&task_run.id);
                        host.decline(
                            &habit_id,
                            "A replayed result was turned back or failed a check.",
                            run.updated_at_epoch_millis,
                        );
                    }
                }
            }

            if task_run.status != RunStatus::Completed {
                continue;
            }
            if verification == ProcedureTraceVerification::Verified {
                self.replayed.remove(&task_run.id);
            }
            let untrusted = definition.taint_untrusted(run, task)
                || task_run
                    .artifacts
                    .iter()
                    .any(Artifact::is_untrusted_context);
            let text = task_run
                .artifacts
                .iter()
                .filter_map(|a| a.text_content.as_deref())
                .collect::<Vec<_>>()
                .join("\n");

            for reference in invoke_command::refs_in(&text) {
                let key = format!("{}:{}:{reference}", task_run.id, task_run.attempt);
                if !self.chosen.first_time(key, MAX_REMEMBERED) {
                    continue;
                }
                let text_habit = host.text_habit_active(&reference);
                let approved = !untrusted
                    && match text_habit {
                        Some(active) => active,
                        None => host.proposable(&reference),
                    };
                if approved && !replayed_by_provider {
                    host.record_miss(&reference);
                }
                host.append_note(note(
                    run, &task.id, &role_id, &reference, approved, untrusted,
                ));
                if approved && text_habit.is_some() {
                    host.append_note(PolicyNote {
                        workflow_run_id: run.id.clone(),
                        task_definition_id: task.id.clone(),
                        allow: false,
                        code: "habit-not-eligible".into(),
                        subject_id: role_id.clone(),
                        resource_id: reference.clone(),
                        reason: format!(
                            "Habit {reference} was not applied: the task that chose it had already finished with its own answer, and a replay can only answer a task before it starts. The answer stands."
                        ),
                        occurred_at_epoch_millis: run.updated_at_epoch_millis,
                    });
                } else if approved {
                    self.queued.push(HabitChoice {
                        run_id: run.id.clone(),
                        task_id: task.id.clone(),
                        role_id: role_id.clone(),
                        reference: reference.clone(),
                    });
                }
            }

            if replayed_by_provider {
                continue;
            }
            if verification != ProcedureTraceVerification::Verified || untrusted {
                continue;
            }
            if !host.first_time(&format!("{}:{}", task_run.id, task_run.attempt)) {
                continue;
            }
            if let Some(source) = source(definition, run, task, task_run, &role_id) {
                host.record_source(source);
            }
        }
    }
}

/// One pass of `observer` over a run with the real ledger, as one write: when the ledger fails, nothing of the pass is
/// kept and the run is read again at its next event.
#[allow(clippy::too_many_arguments)]
pub fn observe_with_ledger(
    observer: &mut HabitReplayObserver,
    ledger: &mut HabitReplayLedger,
    allowed: bool,
    proposable: &dyn Fn(&str) -> bool,
    project: &Project,
    definition: &Definition,
    run: &Run,
) -> Result<(Vec<ProcedureTrace>, Vec<PolicyNote>), LedgerError> {
    let mut trial = observer.clone();
    let recorded = ledger.atomically(|ledger| {
        let mut host = LedgerHost {
            ledger,
            allowed,
            proposable,
            traces: Vec::new(),
            notes: Vec::new(),
            failed: None,
        };
        trial.observe(&mut host, project, definition, run);
        match host.failed {
            Some(e) => Err(e),
            None => Ok((host.traces, host.notes)),
        }
    })?;
    *observer = trial;
    Ok(recorded)
}

fn substring_after<'a>(text: &'a str, delimiter: &str) -> &'a str {
    text.split_once(delimiter).map_or(text, |(_, rest)| rest)
}

fn note(
    run: &Run,
    task_id: &str,
    role_id: &str,
    reference: &str,
    approved: bool,
    untrusted: bool,
) -> PolicyNote {
    PolicyNote {
        workflow_run_id: run.id.clone(),
        task_definition_id: task_id.into(),
        allow: approved,
        code: if approved {
            "habit-invoked"
        } else {
            "habit-ref-ignored"
        }
        .into(),
        subject_id: role_id.into(),
        resource_id: reference.into(),
        reason: if approved {
            format!("The agent chose approved habit {reference}; it runs only through the normal checks and approvals.")
        } else if untrusted {
            format!("Ignored {reference}: the task had read untrusted content.")
        } else {
            format!("Ignored {reference}: it is not an approved habit.")
        },
        occurred_at_epoch_millis: run.updated_at_epoch_millis,
    }
}

fn utf16(text: &str) -> i64 {
    super::kotlin::len_utf16(text) as i64
}

/// `HabitReplayObserver.source`: an accepted agent task whose output is one text artifact, that declares no
/// effect and read nothing untrusted, as a source run.
fn source(
    definition: &Definition,
    run: &Run,
    task: &Task,
    task_run: &TaskRun,
    role_id: &str,
) -> Option<ReplaySourceRun> {
    if !run.roles.iter().any(|r| r == role_id) || task.effectful || definition.redact_objective {
        return None;
    }
    let [artifact] = task_run.artifacts.as_slice() else {
        return None;
    };
    let text = artifact.text_content.as_deref().filter(|t| !t.kblank())?;
    let output = text.to_string();
    let context: Vec<ReplayContextItem> = definition
        .released_dependencies(task)
        .iter()
        .filter_map(|d| run.task_run(d))
        .flat_map(|r| r.artifacts.iter())
        .filter(|a| !definition.excluded_artifact_kinds.contains(&a.kind))
        .filter_map(|a| {
            a.text_content.as_deref().map(|t| ReplayContextItem {
                label: a.label.clone(),
                text: t.to_string(),
            })
        })
        .collect();
    let inputs = ReplayInputs {
        objective: task.objective.clone(),
        criteria: task.acceptance_criteria.clone(),
        context,
    };
    let prompt_chars: i64 = utf16(&inputs.objective)
        + inputs.criteria.iter().map(|c| utf16(c)).sum::<i64>()
        + inputs
            .context
            .iter()
            .map(|c| utf16(&c.text) + utf16(&c.label))
            .sum::<i64>();
    Some(ReplaySourceRun {
        workflow_run_id: run.id.clone(),
        task_run_id: task_run.id.clone(),
        attempt: task_run.attempt,
        role_id: role_id.into(),
        inputs,
        artifact_kind: artifact.kind.clone(),
        prompt_tokens: task_run
            .input_tokens
            .filter(|t| *t > 0)
            .unwrap_or(prompt_chars / 4),
        output_tokens: task_run
            .output_tokens
            .filter(|t| *t > 0)
            .unwrap_or(utf16(&output) / 4),
        output,
        at_epoch_millis: run.updated_at_epoch_millis,
    })
}

#[cfg(test)]
mod tests;
