//! The run machine (`aive_core::workflow::run`, docs/RUST-ENGINE-RUNLOOP.md) across the boundary: one object per live run,
//! four calls (`open`, `step`, `snapshot`, and dropping it). Records cross flat and by copy; the machine never calls back.

use std::sync::{Arc, Mutex};

use aive_core::workflow::run::{
    Artifact, Caps, Clock, Command, Config, Decision, Effect, Entry, Escalation, Event, Executor,
    Fresh, Input, Observation, Reopen, Restore, RunError, RunMachine, SessionStatus, Spec, Spend,
    SpendCap, StepOutput, StopCause, Takeover, Task, TimeLimit, UsageReport, Verdict,
};

use crate::workflow::{condition_of, ConditionKind, TaskRunStatusKind, WorkflowRunStatusKind};
use crate::FfiError;

/// An artifact as the machine tracks it: Kotlin keeps the bodies and sends an id and a key of the content.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RunArtifact {
    /// `ArtifactRef.id`.
    pub id: String,
    /// A key of the artifact's text and uri.
    pub key: String,
    /// Marked `notPassed`.
    pub not_passed: bool,
}

/// A role's token budget.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RoleBudgetFact {
    /// The role.
    pub role: String,
    /// Its budget in tokens (`effectiveTokenBudget`); a role with none is left out.
    pub budget: u64,
}

/// What the gateway reports of a session (`ManagedSessionStatus`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SessionStatusKind {
    /// `Planning`.
    Planning,
    /// `AwaitingApproval`.
    AwaitingApproval,
    /// `Running`.
    Running,
    /// `Completed`.
    Completed,
    /// `Failed`.
    Failed,
    /// `Unknown`.
    Unknown,
}

/// Kotlin's verdict on a finished session's output.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum VerdictKind {
    /// Nothing wrong.
    Pass,
    /// A gate turned the work back.
    GateTurnedBack,
    /// The step's contract is violated.
    ContractViolated,
    /// A compiled output check rejects it.
    Rejected,
}

/// What one session reported this cycle, with Kotlin's verdict on its output.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RunObservation {
    /// The task.
    pub task: String,
    /// The reported status.
    pub status: SessionStatusKind,
    /// The verdict.
    pub verdict: VerdictKind,
    /// Kotlin's wording for the verdict's blocking message.
    pub message: String,
    /// What the session spent since the last report (input plus output tokens), when it reported usage.
    pub usage: Option<u64>,
    /// The artifacts it handed back.
    pub artifacts: Vec<RunArtifact>,
}

/// A creature's time allowance as the keeper set it (`TimeLimit`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum TimeLimitKind {
    /// The queen sets it.
    Auto,
    /// No limit.
    Off,
    /// The keeper's figure, in minutes.
    Minutes {
        /// Minutes of active time.
        minutes: u32,
    },
}

/// `TaskClock`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ClockFact {
    /// The attempt it is for.
    pub attempt: u32,
    /// When the attempt started.
    pub started_at: i64,
    /// The queen's own allowance.
    pub auto_millis: i64,
    /// The queen's own hard stop.
    pub auto_hard_millis: i64,
    /// Closed intervals that do not count.
    pub waited_millis: i64,
    /// An open interval that does not count yet.
    pub waiting_since: Option<i64>,
    /// Heartbeat.
    pub last_seen: i64,
    /// The last sign of life.
    pub progress_at: i64,
    /// Set once, when the soft point passed.
    pub soft_at: Option<i64>,
    /// Active milliseconds when the attempt ended.
    pub active_at_end: Option<i64>,
}

impl From<ClockFact> for Clock {
    fn from(c: ClockFact) -> Self {
        Self {
            attempt: c.attempt,
            started_at: c.started_at,
            auto_millis: c.auto_millis,
            auto_hard_millis: c.auto_hard_millis,
            waited_millis: c.waited_millis,
            waiting_since: c.waiting_since,
            last_seen: c.last_seen,
            progress_at: c.progress_at,
            soft_at: c.soft_at,
            active_at_end: c.active_at_end,
        }
    }
}

impl From<Clock> for ClockFact {
    fn from(c: Clock) -> Self {
        Self {
            attempt: c.attempt,
            started_at: c.started_at,
            auto_millis: c.auto_millis,
            auto_hard_millis: c.auto_hard_millis,
            waited_millis: c.waited_millis,
            waiting_since: c.waiting_since,
            last_seen: c.last_seen,
            progress_at: c.progress_at,
            soft_at: c.soft_at,
            active_at_end: c.active_at_end,
        }
    }
}

/// What executes a task, as far as dispatch reads it.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ExecutorKind {
    /// A role's agent on a provider.
    RoleAgent,
    /// A person decides.
    HumanApproval,
    /// A system executor: dispatched and polled through an integration.
    System,
    /// Anything else.
    Other,
}

/// One provider's concurrency limit.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ProviderLimitFact {
    /// The provider.
    pub provider: String,
    /// Its limit (`perProviderLimits`).
    pub limit: u32,
}

/// The run's dispatch limits and pause.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RunConfigFacts {
    /// `maxConcurrentTasks`.
    pub max_concurrent: u32,
    /// `perProviderLimits`.
    pub provider_limits: Vec<ProviderLimitFact>,
    /// The keeper paused the hive.
    pub paused: bool,
    /// A spend cap stopped the run.
    pub spend_stopped: bool,
    /// The run's takeovers (`WorkflowRun.takeovers`).
    pub takeovers: Vec<RunTakeoverFact>,
}

/// `RoleTakeover` as the machine's budgets read it (`aive_core::workflow::run::Takeover`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RunTakeoverFact {
    /// The role that acts (the Antagonist).
    pub role: String,
    /// `hostRoleId`.
    pub host: String,
    /// `antagonistTokenCeiling`.
    pub ceiling: Option<u64>,
    /// `hostTokensSpentAtGrant`.
    pub host_tokens_at_grant: u64,
    /// Which of the swarm's Antagonists took it.
    pub seat: u32,
}

/// A keeper command or a decided gate (`WorkflowEngine`'s functions of the same names).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum RunCommand {
    /// `approvePlanGate`.
    ApprovePlanGate {
        /// The task.
        task: String,
        /// `isHeldAtEnginePlanGate`: no provider run exists yet.
        engine_plan_gate: bool,
    },
    /// `resolveEscalation`.
    ResolveEscalation {
        /// The task.
        task: String,
        /// Retry (true) or stop.
        approved: bool,
    },
    /// `escalateTimedOut`.
    EscalateTimedOut {
        /// The task.
        task: String,
        /// Kotlin's words.
        reason: String,
    },
    /// `escalateOutcomeUncertain`.
    EscalateOutcomeUncertain {
        /// The task.
        task: String,
        /// Kotlin's words, also the blocking message.
        reason: String,
    },
    /// `completeHumanApprovalTask`.
    CompleteHumanApproval {
        /// The task.
        task: String,
    },
    /// `cancelWorkflow`.
    Cancel,
    /// `setKeeperPause(true)`.
    Pause,
    /// `setKeeperPause(false)`.
    Resume,
    /// `liftSpendPause`.
    LiftSpend {
        /// What each parked task goes back to.
        restores: Vec<RunRestore>,
    },
    /// `WorkflowRuntimeCoordinator.rewind`.
    Rewind {
        /// The tasks that start again, each as `WorkflowRunFactory.create` builds it.
        fresh: Vec<RunFresh>,
    },
}

/// Where one task parked by a spend stop goes back to (`PausedTaskSnapshot`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RunRestore {
    /// The task.
    pub task: String,
    /// The status it was stopped in.
    pub status: TaskRunStatusKind,
    /// Its blocking code then, empty for none.
    pub code: String,
    /// Its blocking message then.
    pub message: String,
    /// Its session was cancelled for the stop: it resumes as a new attempt.
    pub resume_as_retry: bool,
}

/// A task as `WorkflowRunFactory.create` builds it for a rewind.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RunFresh {
    /// The task.
    pub task: String,
    /// Ready, or Blocked.
    pub status: TaskRunStatusKind,
    /// Its blocking code, empty for none.
    pub code: String,
    /// Its blocking message.
    pub message: String,
    /// `assignedRoleId`, empty for none.
    pub role: String,
    /// What the session stopped for the rewind spent after the last poll.
    pub stopped_tokens: u64,
}

/// What has changed in the run since the machine was last given it (`aive_core::workflow::run::Reopen`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RunReopen {
    /// The run's status now.
    pub status: WorkflowRunStatusKind,
    /// The tasks whose facts differ from the ones last sent.
    pub changed: Vec<RunMachineTask>,
    /// Every role's token budget now.
    pub role_budgets: Vec<RoleBudgetFact>,
    /// The run's limits and pause now.
    pub config: RunConfigFacts,
}

/// One task of a run as the machine is opened with it: its run state and the definition facts it reads.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RunMachineTask {
    /// `TaskDefinition.id`.
    pub id: String,
    /// `TaskRun.status`.
    pub status: TaskRunStatusKind,
    /// `TaskRun.attempt`.
    pub attempt: u32,
    /// `blockingReason.code`, empty for none.
    pub code: String,
    /// `blockingReason.message`, empty for none.
    pub message: String,
    /// In `undecidedFailures`.
    pub undecided_failure: bool,
    /// `dependsOn`, without repeats.
    pub depends_on: Vec<String>,
    /// `condition`.
    pub condition: ConditionKind,
    /// The task a non-`Always` condition names.
    pub condition_target: Option<String>,
    /// `executor is TaskExecutor.HumanApproval`.
    pub human_approval: bool,
    /// Kotlin may veto this task's release.
    pub release_check: bool,
    /// `assignedRoleId`, empty for none.
    pub role: String,
    /// Tokens used over every attempt (`usage.totalTokens`).
    pub tokens: u64,
    /// `heldAttempts`.
    pub held_attempts: u32,
    /// The step's enforced token allowance.
    pub allowance: Option<u64>,
    /// The task's artifacts, in order.
    pub artifacts: Vec<RunArtifact>,
    /// `timedOutAttempts`.
    pub timed_out_attempts: u32,
    /// What executes it.
    pub executor: ExecutorKind,
    /// The role whose token budget it counts against, empty for none.
    pub budget_role: String,
    /// `assignedProviderId`, empty for none.
    pub provider: String,
    /// `providerRunId`, empty for none.
    pub provider_run: String,
    /// `retryNotBefore`.
    pub retry_not_before: Option<i64>,
    /// What the task is expected to spend before it reports usage.
    pub estimate: u64,
    /// `isEffectfulStep()`.
    pub effectful: bool,
    /// The keeper's time limit.
    pub time_limit: TimeLimitKind,
    /// The creature's clock, when it has one.
    pub clock: Option<ClockFact>,
    /// The last sign of life Kotlin saw from its session.
    pub progress_at: Option<i64>,
    /// The queen's own allowance for a creature with no clock for this attempt.
    pub auto_millis: i64,
    /// The queen's own hard stop for it.
    pub auto_hard_millis: i64,
    /// It waits on the keeper for a reason the machine cannot see.
    pub awaits: bool,
    /// `externalRunId`, empty for none.
    pub external_run: String,
    /// Its executor integration is not available in this runtime.
    pub unavailable: bool,
}

/// An input to one step.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum RunStepInput {
    /// What Kotlin knows about a working creature's clock this cycle.
    Clock {
        /// The task.
        task: String,
        /// The last sign of life from its session.
        progress_at: Option<i64>,
        /// The queen's own allowance if it needs a new clock.
        auto_millis: i64,
        /// The queen's own hard stop.
        auto_hard_millis: i64,
        /// It waits on the keeper for a reason the machine cannot see.
        awaits: bool,
    },
    /// The spend caps and what has been spent, in micro-dollars.
    Spending {
        /// `runCostCapUsd`.
        run_cost_cap_micros: Option<i64>,
        /// `hourlySpendCapUsd`.
        hourly_cap_micros: Option<i64>,
        /// The run's known cost.
        run_known_micros: i64,
        /// Some of the run's usage was billed but unpriced and not accepted.
        run_unpriced: bool,
        /// The last hour's known cost across runs.
        hourly_known_micros: i64,
        /// Some of the last hour's usage was unpriced.
        hourly_unpriced: bool,
    },
    /// A system executor's integration became available or unavailable.
    Availability {
        /// The task.
        task: String,
        /// Available.
        available: bool,
    },
    /// An integration's answer to a `DispatchExecutor` or `PollExecutor` effect.
    ExecutorObserved {
        /// The task.
        task: String,
        /// The status it reports.
        status: TaskRunStatusKind,
        /// The remote run id, when it has one.
        external_run: Option<String>,
    },
    /// The keeper paused or resumed, or a spend cap stopped or released the run.
    Flags {
        /// Paused.
        paused: bool,
        /// Stopped by a spend cap.
        spend_stopped: bool,
    },
    /// The answer to a `Prepare` effect.
    Prepared {
        /// The task.
        task: String,
        /// The provider the gateway chose.
        provider: String,
        /// The estimate of the task's input tokens.
        estimate: u64,
        /// Held at a plan gate.
        plan_gate: bool,
    },
    /// A `DraftPlan` finished.
    Drafted {
        /// The task.
        task: String,
        /// What it spent.
        tokens: Option<u64>,
        /// A plan text exists.
        plan: bool,
    },
    /// A `DraftPlan` was refused or cut off.
    DraftFailed {
        /// The task.
        task: String,
        /// What it spent, when known.
        tokens: Option<u64>,
    },
    /// A `StartSession` created the session.
    Started {
        /// The task.
        task: String,
        /// The provider.
        provider: String,
        /// The provider's run id.
        provider_run: String,
    },
    /// A `Prepare` cannot be answered with a provider (the task's role is missing or disabled): it fails before it starts.
    PrepareFailed {
        /// The task.
        task: String,
    },
    /// A `StartSession` was refused.
    Refused {
        /// The task.
        task: String,
    },
    /// A keeper command or a decided gate.
    Keeper {
        /// The command.
        command: RunCommand,
    },
    /// A session's report.
    Reconcile {
        /// The report.
        observation: RunObservation,
    },
    /// A role's budget changed (`None`: it has none).
    RoleBudget {
        /// The role.
        role: String,
        /// The budget.
        budget: Option<u64>,
    },
    /// What a stopped session spent after the stop.
    Stopped {
        /// The task.
        task: String,
        /// Its last usage, when it reported any.
        tokens: Option<u64>,
        /// The provider refused to stop it (`cancelFailure`): its words; the usage is then not read.
        refusal: Option<String>,
    },
    /// The clock, epoch milliseconds.
    Tick {
        /// The time.
        now: i64,
    },
    /// A task's failure is marked and its policy not yet run.
    Undecided {
        /// The task.
        task: String,
    },
    /// The failure policy has run.
    Decided {
        /// The task.
        task: String,
    },
    /// A session was observed in this status (Kotlin's mapping of the gateway's).
    Observed {
        /// The task.
        task: String,
        /// The mapped status.
        status: TaskRunStatusKind,
    },
    /// Kotlin's answer to a `CheckRelease` effect: release the task.
    Release {
        /// The task.
        task: String,
    },
    /// Kotlin's answer to a `CheckRelease` effect: veto it.
    Veto {
        /// The task.
        task: String,
        /// The blocking code.
        code: String,
        /// The blocking message.
        message: String,
        /// Cancel the task (a policy denial) instead of holding it.
        cancel: bool,
    },
}

/// What changed on one task.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RunTaskDelta {
    /// The task.
    pub task: String,
    /// The new status, when it changed.
    pub status: Option<TaskRunStatusKind>,
    /// The new blocking code (empty clears it), when it changed.
    pub code: Option<String>,
    /// The new blocking message, when it changed.
    pub message: Option<String>,
    /// The new attempt, when it changed.
    pub attempt: Option<u32>,
    /// The new held attempts, when they changed.
    pub held_attempts: Option<u32>,
    /// The new timed-out attempts, when they changed.
    pub timed_out_attempts: Option<u32>,
    /// The new token total, when it changed.
    pub tokens: Option<u64>,
    /// The new provider, when it changed (empty clears it).
    pub provider: Option<String>,
    /// The new provider run id, when it changed (empty clears it).
    pub provider_run: Option<String>,
    /// The new external run id, when it changed.
    pub external_run: Option<String>,
    /// The creature's clock, when it changed and there is one.
    pub clock: Option<ClockFact>,
    /// The creature's clock was taken away (a rewind): the task has none now.
    pub clock_cleared: bool,
    /// The artifact ids now (in order), when the artifacts changed.
    pub artifact_ids: Option<Vec<String>>,
}

/// What the keeper has to decide (`aive_core::workflow::run::Decision`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum RunDecision {
    /// The step is a person's.
    HumanApproval,
    /// A drafted plan waits.
    PlanGate,
    /// The task was escalated.
    Escalated {
        /// Why.
        why: RunEscalation,
    },
}

/// Why a task was escalated (`aive_core::workflow::run::Escalation`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum RunEscalation {
    /// An effect may or may not have happened; Kotlin words it.
    OutcomeUncertain,
    /// The words Kotlin sent in.
    Given {
        /// The words.
        reason: String,
    },
}

/// Which usage report an entry stands for (`aive_core::workflow::run::UsageReport`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum UsageReportKind {
    /// A session under way.
    Observed,
    /// A session after it was stopped.
    Stopped,
}

/// A journal entry to append, named as Kotlin names its `WorkflowEvent` (`aive_core::workflow::run::Event`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum RunEvent {
    /// The run ended well.
    WorkflowCompleted,
    /// The run was cancelled.
    WorkflowCancelled,
    /// The keeper rejected an escalation, which ends the run.
    WorkflowFailed,
    /// A task finished.
    TaskCompleted {
        /// The task.
        task: String,
    },
    /// A task was cancelled with its run.
    TaskCancelled {
        /// The task.
        task: String,
    },
    /// The keeper rejected the task's escalation.
    TaskFailed {
        /// The task.
        task: String,
    },
    /// The keeper has something to decide.
    HumanDecisionRequired {
        /// The task.
        task: String,
        /// What.
        decision: RunDecision,
    },
    /// A task was handed to the keeper.
    TaskEscalated {
        /// The task.
        task: String,
        /// Why.
        why: RunEscalation,
    },
    /// A session started: the role that acts.
    AgentAssigned {
        /// The task.
        task: String,
        /// The acting role.
        role: String,
    },
    /// A session started: Kotlin names the executor.
    ExecutorAssigned {
        /// The task.
        task: String,
    },
    /// A session started.
    TaskStarted {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
    },
    /// A session reported usage.
    ProviderUsageRecorded {
        /// The task.
        task: String,
        /// Which report.
        report: UsageReportKind,
    },
    /// An output check rejected the task's output.
    VerificationFailed {
        /// The task.
        task: String,
        /// The verdict's message.
        reason: String,
    },
    /// An artifact is new on the task.
    ArtifactCreated {
        /// The task.
        task: String,
        /// Its id.
        artifact: String,
    },
    /// A provider refused to stop a session.
    ExternalRunCancelFailed {
        /// The task.
        task: String,
        /// The provider's run id.
        run_id: String,
        /// The provider's words.
        reason: String,
    },
}

/// Why a session is stopped (`aive_core::workflow::run::StopCause`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum StopCauseKind {
    /// Its hard stop passed.
    Deadline,
    /// Its role's token budget is spent.
    RoleBudget,
    /// Its step's token allowance is spent.
    Allowance,
}

/// The spend cap that was reached (`aive_core::workflow::run::SpendCap`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SpendCapReached {
    /// The run's cost.
    RunCost,
    /// The run's cost, some of which has no price.
    RunCostUnknown,
    /// The last hour's cost.
    Hourly,
}

/// Something for Kotlin to do (`aive_core::workflow::run::Effect`, which says what answers each).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum RunEffect {
    /// Choose a provider and build the request.
    Prepare {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
    },
    /// Draft the plan.
    DraftPlan {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
        /// The provider chosen.
        provider: String,
    },
    /// Start the session.
    StartSession {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
        /// The provider chosen.
        provider: String,
        /// It starts as a planning session.
        planning: bool,
    },
    /// Stop the session.
    CancelSession {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
        /// Why.
        why: StopCauseKind,
    },
    /// Say whether the task may be released.
    CheckRelease {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
        /// A person's approval upstream of it was granted.
        granted: bool,
    },
    /// Start the task on its integration.
    DispatchExecutor {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
    },
    /// Ask the task's integration how it stands.
    PollExecutor {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
    },
    /// The task passed its soft deadline.
    NoteSoftDeadline {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
    },
    /// Open the gate where the keeper decides about an effect whose outcome is unknown.
    EnsureGate {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
    },
    /// A spend cap was reached.
    SpendStop {
        /// Which.
        cap: SpendCapReached,
    },
}

/// What a step answers.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RunStepOutput {
    /// Changed tasks, in run order.
    pub deltas: Vec<RunTaskDelta>,
    /// The run's new status, when it changed.
    pub run_status: Option<WorkflowRunStatusKind>,
    /// Journal entries, in decision order.
    pub events: Vec<RunEvent>,
    /// Effects asked.
    pub effects: Vec<RunEffect>,
    /// Whether the run changed.
    pub persist: bool,
}

/// One live run's machine.
#[derive(Debug, uniffi::Object)]
pub struct NativeRunMachine {
    machine: Mutex<RunMachine>,
}

#[uniffi::export]
impl NativeRunMachine {
    /// Opens a machine over a run held as flat facts, in run order.
    #[uniffi::constructor]
    pub fn open(
        status: WorkflowRunStatusKind,
        tasks: Vec<RunMachineTask>,
        role_budgets: Vec<RoleBudgetFact>,
        config: RunConfigFacts,
    ) -> Arc<Self> {
        let entries = tasks.into_iter().map(entry).collect();
        let mut machine = RunMachine::open_with(status.into(), entries, config.into());
        // Set, never stepped: a step runs every pass, and what it decided (a task asked about, a gate opened, the
        // tasks released) would be thrown away here while the machine went on believing Kotlin had been told.
        for b in role_budgets {
            machine.set_role_budget(b.role, b.budget);
        }
        Arc::new(Self {
            machine: Mutex::new(machine),
        })
    }

    /// Advances the run by `inputs`: one crossing per cycle. A refused input leaves the machine as it was.
    pub fn step(&self, inputs: Vec<RunStepInput>) -> Result<RunStepOutput, FfiError> {
        self.step_passes(None, inputs, aive_core::workflow::run::passes::ALL)
    }

    /// [`step`](Self::step) running only the passes in the `passes` mask (`aive_core::workflow::run::passes`), after bringing
    /// the machine up to the run as it is now when `run` is given (`RunMachine::reopen`). A refused input leaves the machine
    /// as `run` made it.
    pub fn step_passes(
        &self,
        run: Option<RunReopen>,
        inputs: Vec<RunStepInput>,
        passes: u32,
    ) -> Result<RunStepOutput, FfiError> {
        let inputs: Vec<Input> = inputs
            .into_iter()
            .map(|i| match i {
                RunStepInput::Tick { now } => Input::Tick { now },
                RunStepInput::Clock {
                    task,
                    progress_at,
                    auto_millis,
                    auto_hard_millis,
                    awaits,
                } => Input::Clock {
                    task,
                    progress_at,
                    auto_millis,
                    auto_hard_millis,
                    awaits,
                },
                RunStepInput::Spending {
                    run_cost_cap_micros,
                    hourly_cap_micros,
                    run_known_micros,
                    run_unpriced,
                    hourly_known_micros,
                    hourly_unpriced,
                } => Input::Spending {
                    caps: Caps {
                        run_cost_micros: run_cost_cap_micros,
                        hourly_micros: hourly_cap_micros,
                    },
                    spend: Spend {
                        run_known_micros,
                        run_unpriced,
                        hourly_known_micros,
                        hourly_unpriced,
                    },
                },
                RunStepInput::Availability { task, available } => {
                    Input::Availability { task, available }
                }
                RunStepInput::ExecutorObserved {
                    task,
                    status,
                    external_run,
                } => Input::ExecutorObserved {
                    task,
                    status: status.into(),
                    external_run,
                },
                RunStepInput::Flags {
                    paused,
                    spend_stopped,
                } => Input::Flags {
                    paused,
                    spend_stopped,
                },
                RunStepInput::Prepared {
                    task,
                    provider,
                    estimate,
                    plan_gate,
                } => Input::Prepared {
                    task,
                    provider,
                    estimate,
                    plan_gate,
                },
                RunStepInput::Drafted { task, tokens, plan } => {
                    Input::Drafted { task, tokens, plan }
                }
                RunStepInput::DraftFailed { task, tokens } => Input::DraftFailed { task, tokens },
                RunStepInput::Started {
                    task,
                    provider,
                    provider_run,
                } => Input::Started {
                    task,
                    provider,
                    provider_run,
                },
                RunStepInput::PrepareFailed { task } => Input::PrepareFailed { task },
                RunStepInput::Refused { task } => Input::Refused { task },
                RunStepInput::Keeper { command } => Input::Keeper(match command {
                    RunCommand::ApprovePlanGate {
                        task,
                        engine_plan_gate,
                    } => Command::ApprovePlanGate {
                        task,
                        engine_plan_gate,
                    },
                    RunCommand::ResolveEscalation { task, approved } => {
                        Command::ResolveEscalation { task, approved }
                    }
                    RunCommand::EscalateTimedOut { task, reason } => {
                        Command::EscalateTimedOut { task, reason }
                    }
                    RunCommand::EscalateOutcomeUncertain { task, reason } => {
                        Command::EscalateOutcomeUncertain { task, reason }
                    }
                    RunCommand::CompleteHumanApproval { task } => {
                        Command::CompleteHumanApproval { task }
                    }
                    RunCommand::Cancel => Command::Cancel,
                    RunCommand::Pause => Command::Pause,
                    RunCommand::Resume => Command::Resume,
                    RunCommand::LiftSpend { restores } => Command::LiftSpend {
                        restores: restores
                            .into_iter()
                            .map(|r| Restore {
                                task: r.task,
                                status: r.status.into(),
                                code: r.code,
                                message: r.message,
                                resume_as_retry: r.resume_as_retry,
                            })
                            .collect(),
                    },
                    RunCommand::Rewind { fresh } => Command::Rewind {
                        fresh: fresh
                            .into_iter()
                            .map(|f| Fresh {
                                task: f.task,
                                status: f.status.into(),
                                code: f.code,
                                message: f.message,
                                role: f.role,
                                stopped_tokens: f.stopped_tokens,
                            })
                            .collect(),
                    },
                }),
                RunStepInput::Reconcile { observation: o } => Input::Reconcile(Observation {
                    task: o.task,
                    status: match o.status {
                        SessionStatusKind::Planning => SessionStatus::Planning,
                        SessionStatusKind::AwaitingApproval => SessionStatus::AwaitingApproval,
                        SessionStatusKind::Running => SessionStatus::Running,
                        SessionStatusKind::Completed => SessionStatus::Completed,
                        SessionStatusKind::Failed => SessionStatus::Failed,
                        SessionStatusKind::Unknown => SessionStatus::Unknown,
                    },
                    verdict: match o.verdict {
                        VerdictKind::Pass => Verdict::Pass,
                        VerdictKind::GateTurnedBack => Verdict::GateTurnedBack,
                        VerdictKind::ContractViolated => Verdict::ContractViolated,
                        VerdictKind::Rejected => Verdict::Rejected,
                    },
                    message: o.message,
                    usage: o.usage,
                    artifacts: o.artifacts.into_iter().map(artifact).collect(),
                }),
                RunStepInput::RoleBudget { role, budget } => Input::RoleBudget { role, budget },
                RunStepInput::Stopped {
                    task,
                    tokens,
                    refusal,
                } => Input::Stopped {
                    task,
                    tokens,
                    refusal,
                },
                RunStepInput::Undecided { task } => Input::Undecided { task },
                RunStepInput::Decided { task } => Input::Decided { task },
                RunStepInput::Observed { task, status } => Input::Observed {
                    task,
                    status: status.into(),
                },
                RunStepInput::Release { task } => Input::Release { task },
                RunStepInput::Veto {
                    task,
                    code,
                    message,
                    cancel,
                } => Input::Veto {
                    task,
                    code,
                    message,
                    cancel,
                },
            })
            .collect();
        let mut machine = self
            .machine
            .lock()
            .map_err(|_| refused("the run machine's lock was poisoned"))?;
        if let Some(run) = run {
            machine
                .reopen(Reopen {
                    status: run.status.into(),
                    changed: run.changed.into_iter().map(entry).collect(),
                    config: run.config.into(),
                    budgets: run
                        .role_budgets
                        .into_iter()
                        .map(|b| (b.role, b.budget))
                        .collect(),
                })
                .map_err(run_error)?;
        }
        let out = machine.step_passes(&inputs, passes).map_err(run_error)?;
        Ok(output(out))
    }

    /// The canonical snapshot of the run (`aive_core::workflow::run::RunMachine::snapshot`).
    pub fn snapshot(&self) -> Result<String, FfiError> {
        Ok(self
            .machine
            .lock()
            .map_err(|_| refused("the run machine's lock was poisoned"))?
            .snapshot())
    }
}

impl From<RunConfigFacts> for Config {
    fn from(config: RunConfigFacts) -> Self {
        Self {
            max_concurrent: config.max_concurrent,
            provider_limits: config
                .provider_limits
                .into_iter()
                .map(|l| (l.provider, l.limit))
                .collect(),
            paused: config.paused,
            spend_stopped: config.spend_stopped,
            takeovers: config
                .takeovers
                .into_iter()
                .map(|k| Takeover {
                    role: k.role,
                    host: k.host,
                    ceiling: k.ceiling,
                    host_tokens_at_grant: k.host_tokens_at_grant,
                    seat: k.seat,
                })
                .collect(),
        }
    }
}

fn entry(t: RunMachineTask) -> Entry {
    Entry {
        spec: Spec {
            id: t.id.clone(),
            depends_on: t.depends_on,
            condition: condition_of(t.condition, t.condition_target),
            human_approval: t.human_approval,
            release_check: t.release_check,
            allowance: t.allowance,
            executor: match t.executor {
                ExecutorKind::RoleAgent => Executor::RoleAgent,
                ExecutorKind::HumanApproval => Executor::HumanApproval,
                ExecutorKind::System => Executor::System,
                ExecutorKind::Other => Executor::Other,
            },
            budget_role: t.budget_role,
            effectful: t.effectful,
            time_limit: match t.time_limit {
                TimeLimitKind::Auto => TimeLimit::Auto,
                TimeLimitKind::Off => TimeLimit::Off,
                TimeLimitKind::Minutes { minutes } => TimeLimit::Minutes(minutes),
            },
        },
        task: Task {
            id: t.id,
            status: t.status.into(),
            attempt: t.attempt,
            code: t.code,
            message: t.message,
            undecided_failure: t.undecided_failure,
            role: t.role,
            tokens: t.tokens,
            held_attempts: t.held_attempts,
            artifacts: t.artifacts.into_iter().map(artifact).collect(),
            timed_out_attempts: t.timed_out_attempts,
            provider: t.provider,
            provider_run: t.provider_run,
            retry_not_before: t.retry_not_before,
            estimate: t.estimate,
            external_run: t.external_run,
            unavailable: t.unavailable,
            clock: t.clock.map(Into::into),
            progress_at: t.progress_at,
            auto_millis: t.auto_millis,
            auto_hard_millis: t.auto_hard_millis,
            awaits: t.awaits,
        },
    }
}

fn artifact(a: RunArtifact) -> Artifact {
    Artifact {
        id: a.id,
        key: a.key,
        not_passed: a.not_passed,
    }
}

fn refused(reason: &str) -> FfiError {
    FfiError::Run {
        reason: reason.to_owned(),
    }
}

fn run_error(error: RunError) -> FfiError {
    FfiError::Run {
        reason: match error {
            RunError::IllegalTransition { from, to } => format!(
                "Illegal task transition: {} -> {}",
                aive_core::workflow::run::status_name(from),
                aive_core::workflow::run::status_name(to)
            ),
            RunError::UnknownTask(task) => format!("Task {task} is not in the run"),
            RunError::NotPending(task) => format!("Task {task} has no question pending"),
            RunError::RunFinished => "Workflow is already finished".to_owned(),
            RunError::NotHumanApproval(task) => {
                format!("Task {task} is not a human approval gate")
            }
        },
    }
}

fn output(out: StepOutput) -> RunStepOutput {
    RunStepOutput {
        deltas: out
            .deltas
            .into_iter()
            .map(|d| RunTaskDelta {
                task: d.task,
                status: d.status.map(Into::into),
                code: d.code,
                message: d.message,
                attempt: d.attempt,
                held_attempts: d.held_attempts,
                timed_out_attempts: d.timed_out_attempts,
                tokens: d.tokens,
                provider: d.provider,
                provider_run: d.provider_run,
                external_run: d.external_run,
                clock: d.clock.flatten().map(Into::into),
                clock_cleared: d.clock == Some(None),
                artifact_ids: d.artifact_ids,
            })
            .collect(),
        run_status: out.run_status.map(Into::into),
        events: out.events.into_iter().map(Into::into).collect(),
        effects: out.effects.into_iter().map(Into::into).collect(),
        persist: out.persist,
    }
}

impl From<Escalation> for RunEscalation {
    fn from(why: Escalation) -> Self {
        match why {
            Escalation::OutcomeUncertain => Self::OutcomeUncertain,
            Escalation::Given(reason) => Self::Given { reason },
        }
    }
}

impl From<Event> for RunEvent {
    fn from(event: Event) -> Self {
        match event {
            Event::WorkflowCompleted => Self::WorkflowCompleted,
            Event::WorkflowCancelled => Self::WorkflowCancelled,
            Event::WorkflowFailed => Self::WorkflowFailed,
            Event::TaskCompleted { task } => Self::TaskCompleted { task },
            Event::TaskCancelled { task } => Self::TaskCancelled { task },
            Event::TaskFailed { task } => Self::TaskFailed { task },
            Event::HumanDecisionRequired { task, decision } => Self::HumanDecisionRequired {
                task,
                decision: match decision {
                    Decision::HumanApproval => RunDecision::HumanApproval,
                    Decision::PlanGate => RunDecision::PlanGate,
                    Decision::Escalated(why) => RunDecision::Escalated { why: why.into() },
                },
            },
            Event::TaskEscalated { task, why } => Self::TaskEscalated {
                task,
                why: why.into(),
            },
            Event::AgentAssigned { task, role } => Self::AgentAssigned { task, role },
            Event::ExecutorAssigned { task } => Self::ExecutorAssigned { task },
            Event::TaskStarted { task, attempt } => Self::TaskStarted { task, attempt },
            Event::ProviderUsageRecorded { task, report } => Self::ProviderUsageRecorded {
                task,
                report: match report {
                    UsageReport::Observed => UsageReportKind::Observed,
                    UsageReport::Stopped => UsageReportKind::Stopped,
                },
            },
            Event::VerificationFailed { task, reason } => Self::VerificationFailed { task, reason },
            Event::ArtifactCreated { task, artifact } => Self::ArtifactCreated { task, artifact },
            Event::ExternalRunCancelFailed {
                task,
                run_id,
                reason,
            } => Self::ExternalRunCancelFailed {
                task,
                run_id,
                reason,
            },
        }
    }
}

impl From<Effect> for RunEffect {
    fn from(effect: Effect) -> Self {
        match effect {
            Effect::Prepare { task, attempt } => Self::Prepare { task, attempt },
            Effect::DraftPlan {
                task,
                attempt,
                provider,
            } => Self::DraftPlan {
                task,
                attempt,
                provider,
            },
            Effect::StartSession {
                task,
                attempt,
                provider,
                planning,
            } => Self::StartSession {
                task,
                attempt,
                provider,
                planning,
            },
            Effect::CancelSession { task, attempt, why } => Self::CancelSession {
                task,
                attempt,
                why: match why {
                    StopCause::Deadline => StopCauseKind::Deadline,
                    StopCause::RoleBudget => StopCauseKind::RoleBudget,
                    StopCause::Allowance => StopCauseKind::Allowance,
                },
            },
            Effect::CheckRelease {
                task,
                attempt,
                granted,
            } => Self::CheckRelease {
                task,
                attempt,
                granted,
            },
            Effect::DispatchExecutor { task, attempt } => Self::DispatchExecutor { task, attempt },
            Effect::PollExecutor { task, attempt } => Self::PollExecutor { task, attempt },
            Effect::NoteSoftDeadline { task, attempt } => Self::NoteSoftDeadline { task, attempt },
            Effect::EnsureGate { task, attempt } => Self::EnsureGate { task, attempt },
            Effect::SpendStop(cap) => Self::SpendStop {
                cap: match cap {
                    SpendCap::RunCost => SpendCapReached::RunCost,
                    SpendCap::RunCostUnknown => SpendCapReached::RunCostUnknown,
                    SpendCap::Hourly => SpendCapReached::Hourly,
                },
            },
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn task(id: &str, status: TaskRunStatusKind) -> RunMachineTask {
        RunMachineTask {
            id: id.into(),
            status,
            attempt: 1,
            code: String::new(),
            message: String::new(),
            undecided_failure: false,
            depends_on: Vec::new(),
            condition: ConditionKind::Always,
            condition_target: None,
            human_approval: false,
            release_check: false,
            role: String::new(),
            tokens: 0,
            held_attempts: 0,
            allowance: None,
            artifacts: Vec::new(),
            timed_out_attempts: 0,
            executor: ExecutorKind::Other,
            budget_role: String::new(),
            provider: String::new(),
            provider_run: String::new(),
            retry_not_before: None,
            estimate: 0,
            effectful: false,
            external_run: String::new(),
            unavailable: false,
            time_limit: TimeLimitKind::Off,
            clock: None,
            progress_at: None,
            auto_millis: 0,
            auto_hard_millis: 0,
            awaits: false,
        }
    }

    fn config() -> RunConfigFacts {
        RunConfigFacts {
            max_concurrent: 4,
            provider_limits: Vec::new(),
            paused: false,
            spend_stopped: false,
            takeovers: Vec::new(),
        }
    }

    #[test]
    fn a_takeover_crosses_and_its_ceiling_holds_at_the_first_step() {
        let mut done = task("done", TaskRunStatusKind::Completed);
        done.role = "antagonist".into();
        done.tokens = 50;
        let mut next = task("next", TaskRunStatusKind::Ready);
        next.executor = ExecutorKind::RoleAgent;
        next.budget_role = "host".into();
        let mut config = config();
        config.takeovers = vec![RunTakeoverFact {
            role: "antagonist".into(),
            host: "host".into(),
            ceiling: Some(50),
            host_tokens_at_grant: 0,
            seat: 0,
        }];
        let machine = NativeRunMachine::open(
            WorkflowRunStatusKind::Running,
            vec![done, next],
            Vec::new(),
            config,
        );
        let out = machine.step(vec![RunStepInput::Tick { now: 1 }]).unwrap();
        assert!(out.effects.is_empty());
        assert_eq!(out.deltas[0].status, Some(TaskRunStatusKind::Blocked));
        assert_eq!(out.deltas[0].code.as_deref(), Some("ROLE_BUDGET_SPENT"));
    }

    #[test]
    fn a_finished_dependency_releases_what_waits_and_a_vetoed_release_is_asked_about() {
        let mut a = task("a", TaskRunStatusKind::Completed);
        a.attempt = 1;
        let mut b = task("b", TaskRunStatusKind::Blocked);
        b.depends_on = vec!["a".into()];
        b.release_check = true;
        let machine = NativeRunMachine::open(
            WorkflowRunStatusKind::Running,
            vec![a, b],
            Vec::new(),
            config(),
        );
        let out = machine.step(vec![RunStepInput::Tick { now: 1 }]).unwrap();
        assert_eq!(out.effects.len(), 1);
        assert!(matches!(
            out.effects[0],
            RunEffect::CheckRelease { granted: false, .. }
        ));
        assert!(machine
            .step(vec![RunStepInput::Release { task: "zz".into() }])
            .is_err());
        let out = machine
            .step(vec![RunStepInput::Release { task: "b".into() }])
            .unwrap();
        assert_eq!(out.deltas[0].status, Some(TaskRunStatusKind::Ready));
    }

    #[test]
    fn opening_with_a_role_budget_asks_about_nothing_until_a_step_does() {
        let mut a = task("a", TaskRunStatusKind::Ready);
        a.executor = ExecutorKind::RoleAgent;
        a.budget_role = "r".into();
        let machine = NativeRunMachine::open(
            WorkflowRunStatusKind::Running,
            vec![a],
            vec![RoleBudgetFact {
                role: "r".into(),
                budget: 100,
            }],
            config(),
        );
        let out = machine.step(vec![RunStepInput::Tick { now: 1 }]).unwrap();
        assert_eq!(out.effects.len(), 1);
        assert!(matches!(out.effects[0], RunEffect::Prepare { .. }));
    }

    #[test]
    fn a_spent_role_budget_stops_the_session_and_parks_the_task() {
        let mut a = task("a", TaskRunStatusKind::Running);
        a.role = "r".into();
        let machine = NativeRunMachine::open(
            WorkflowRunStatusKind::Running,
            vec![a],
            vec![RoleBudgetFact {
                role: "r".into(),
                budget: 100,
            }],
            config(),
        );
        let out = machine
            .step(vec![RunStepInput::Reconcile {
                observation: RunObservation {
                    task: "a".into(),
                    status: SessionStatusKind::Running,
                    verdict: VerdictKind::Pass,
                    message: String::new(),
                    usage: Some(120),
                    artifacts: Vec::new(),
                },
            }])
            .unwrap();
        assert!(matches!(
            out.effects[0],
            RunEffect::CancelSession {
                why: StopCauseKind::RoleBudget,
                ..
            }
        ));
        assert_eq!(out.deltas[0].status, Some(TaskRunStatusKind::Blocked));
        assert_eq!(out.deltas[0].held_attempts, Some(1));
    }

    #[test]
    fn a_rewind_starts_the_chosen_tasks_again_and_a_pause_gates_dispatch() {
        let machine = NativeRunMachine::open(
            WorkflowRunStatusKind::Running,
            vec![
                task("a", TaskRunStatusKind::Completed),
                task("b", TaskRunStatusKind::Failed),
            ],
            Vec::new(),
            config(),
        );
        let out = machine
            .step(vec![
                RunStepInput::Keeper {
                    command: RunCommand::Pause,
                },
                RunStepInput::Keeper {
                    command: RunCommand::Rewind {
                        fresh: vec![RunFresh {
                            task: "b".into(),
                            status: TaskRunStatusKind::Ready,
                            code: String::new(),
                            message: String::new(),
                            role: String::new(),
                            stopped_tokens: 7,
                        }],
                    },
                },
            ])
            .unwrap();
        let b = out.deltas.iter().find(|d| d.task == "b").unwrap();
        assert_eq!(b.status, Some(TaskRunStatusKind::Ready));
        assert_eq!(b.attempt, Some(2));
        assert_eq!(b.tokens, Some(7));
        assert!(!out
            .effects
            .iter()
            .any(|e| matches!(e, RunEffect::Prepare { .. })));
        // Not stopped by a spend cap: lifting it changes nothing.
        let out = machine
            .step(vec![RunStepInput::Keeper {
                command: RunCommand::LiftSpend {
                    restores: Vec::new(),
                },
            }])
            .unwrap();
        assert!(out.deltas.is_empty());
    }

    #[test]
    fn a_rewind_says_the_creatures_clock_was_cleared() {
        let mut a = task("a", TaskRunStatusKind::Running);
        a.time_limit = TimeLimitKind::Minutes { minutes: 5 };
        let machine = NativeRunMachine::open(
            WorkflowRunStatusKind::Running,
            vec![a],
            Vec::new(),
            config(),
        );
        let out = machine
            .step(vec![RunStepInput::Tick { now: 1_000 }])
            .unwrap();
        assert!(out.deltas[0].clock.is_some() && !out.deltas[0].clock_cleared);
        let out = machine
            .step(vec![RunStepInput::Keeper {
                command: RunCommand::Rewind {
                    fresh: vec![RunFresh {
                        task: "a".into(),
                        status: TaskRunStatusKind::Ready,
                        code: String::new(),
                        message: String::new(),
                        role: String::new(),
                        stopped_tokens: 0,
                    }],
                },
            }])
            .unwrap();
        assert!(out.deltas[0].clock.is_none() && out.deltas[0].clock_cleared);
    }

    #[test]
    fn cancelling_a_run_cancels_what_is_unfinished_and_journals_it() {
        let machine = NativeRunMachine::open(
            WorkflowRunStatusKind::Running,
            vec![
                task("a", TaskRunStatusKind::Completed),
                task("b", TaskRunStatusKind::Running),
            ],
            Vec::new(),
            config(),
        );
        let out = machine
            .step(vec![RunStepInput::Keeper {
                command: RunCommand::Cancel,
            }])
            .unwrap();
        assert_eq!(out.run_status, Some(WorkflowRunStatusKind::Cancelled));
        assert_eq!(out.events.len(), 2);
        assert!(machine
            .step(vec![RunStepInput::Keeper {
                command: RunCommand::ResolveEscalation {
                    task: "b".into(),
                    approved: true
                }
            }])
            .is_err());
    }

    #[test]
    fn a_system_task_is_dispatched_once_and_polled_once_running() {
        let mut a = task("a", TaskRunStatusKind::Ready);
        a.executor = ExecutorKind::System;
        let machine = NativeRunMachine::open(
            WorkflowRunStatusKind::Running,
            vec![a],
            Vec::new(),
            config(),
        );
        let out = machine.step(vec![RunStepInput::Tick { now: 1 }]).unwrap();
        assert!(matches!(out.effects[0], RunEffect::DispatchExecutor { .. }));
        assert!(machine
            .step(vec![RunStepInput::Tick { now: 2 }])
            .unwrap()
            .effects
            .is_empty());
        let out = machine
            .step(vec![RunStepInput::ExecutorObserved {
                task: "a".into(),
                status: TaskRunStatusKind::Running,
                external_run: Some("x1".into()),
            }])
            .unwrap();
        assert_eq!(out.deltas[0].external_run.as_deref(), Some("x1"));
        assert!(matches!(out.effects[0], RunEffect::PollExecutor { .. }));
    }

    #[test]
    fn a_creature_past_its_ceiling_is_failed_and_its_session_cancelled() {
        let mut a = task("a", TaskRunStatusKind::Running);
        a.time_limit = TimeLimitKind::Minutes { minutes: 1 };
        let machine = NativeRunMachine::open(
            WorkflowRunStatusKind::Running,
            vec![a],
            Vec::new(),
            config(),
        );
        let first = machine
            .step(vec![RunStepInput::Tick { now: 1_000 }])
            .unwrap();
        assert!(first.effects.is_empty());
        // A gap of more than two minutes is the app being away and does not count: the clock is looked at every minute.
        let mut stopped = None;
        for minute in 1..=7 {
            let out = machine
                .step(vec![RunStepInput::Tick {
                    now: 1_000 + minute * 60_000,
                }])
                .unwrap();
            if out.deltas.iter().any(|d| d.status.is_some()) {
                stopped = Some(out);
            }
        }
        let out = stopped.expect("the creature is stopped at its ceiling");
        assert_eq!(out.deltas[0].status, Some(TaskRunStatusKind::Failed));
        assert_eq!(out.deltas[0].timed_out_attempts, Some(1));
        assert!(matches!(
            out.effects[0],
            RunEffect::CancelSession {
                why: StopCauseKind::Deadline,
                ..
            }
        ));
    }

    #[test]
    fn an_opened_machine_snapshots_and_an_idle_step_changes_nothing() {
        let machine = NativeRunMachine::open(
            WorkflowRunStatusKind::Running,
            vec![
                task("b", TaskRunStatusKind::Ready),
                task("a", TaskRunStatusKind::Completed),
            ],
            Vec::new(),
            config(),
        );
        let before = machine.snapshot().unwrap();
        assert_eq!(
            before,
            "run=Running a:Completed:1:-:-:0:0:0:0:-:-:-:0:-:-:- b:Ready:1:-:-:0:0:0:0:-:-:-:0:-:-:-"
        );
        let out = machine.step(vec![RunStepInput::Tick { now: 7 }]).unwrap();
        assert!(
            !out.persist
                && out.deltas.is_empty()
                && out.events.is_empty()
                && out.effects.is_empty()
        );
        assert_eq!(machine.snapshot().unwrap(), before);
    }
}
