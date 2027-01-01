//! The run machine of docs/RUST-ENGINE-RUNLOOP.md: one state machine per live workflow run. It is fed
//! inputs and answers with deltas, events and effects; it never calls out, reads no clock and does no I/O.
//!
//! [`RunMachine::open`] takes a run as flat facts, [`RunMachine::snapshot`] renders it back, and [`RunMachine::step`]
//! applies the inputs and runs the [`passes`]; a step with nothing to do answers with nothing (zero work and
//! `persist == false`, invariant 2 of the design). The app runs on it through `WorkflowEngine` and `RunMachineDriver`.

use super::cancel::cancelled_flags;
use super::graph::Condition;
use super::readiness::{self, Definition, RunState, RunStatus, RunTask, Settlement, Why};
use super::status::{self, TaskFact, WorkflowStatus};
use super::transitions::can_transition;
use crate::antagonist::{self, Brought};
use std::collections::BTreeMap;

/// The passes of a step, as a mask for [`RunMachine::step_passes`]. A step runs them in this order.
pub mod passes {
    /// `releaseRoleBudgetHolds`.
    pub const BUDGET_HOLDS: u32 = 1;
    /// `stopRolesOverBudget` and `stopStepsOverAllowance`.
    pub const STOPS: u32 = 2;
    /// Creature clocks and their deadlines.
    pub const DEADLINES: u32 = 4;
    /// The spend breakers.
    pub const SPEND: u32 = 8;
    /// Readiness settling.
    pub const SETTLE: u32 = 16;
    /// Executor dispatch and poll: what is asked of the integrations.
    pub const SYSTEM: u32 = 32;
    /// `dispatchReadyTasks`' asks.
    pub const DISPATCH: u32 = 64;
    /// System tasks blocked because their integration is gone, and released when it is back. Runs just before `SYSTEM`.
    pub const AVAILABILITY: u32 = 128;
    /// Every pass: what [`super::RunMachine::step`] runs.
    pub const ALL: u32 = 255;
}

/// What executes a task, as far as dispatch reads it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Executor {
    /// A role's agent on a provider: asked about, then started.
    RoleAgent,
    /// A person decides: the task waits AwaitingApproval at once.
    HumanApproval,
    /// A system executor (a script, a test run, a deployment, a repository operation, a nested workflow, a distributed
    /// lease, a GitHub action, an external service): dispatched and polled through an integration.
    System,
    /// Anything else: nothing here starts it.
    Other,
}

/// A creature's time allowance as the keeper set it (`TimeLimit`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TimeLimit {
    /// The queen sets it when the attempt starts.
    Auto,
    /// No limit.
    Off,
    /// The keeper's own figure for active time, in minutes.
    Minutes(u32),
}

/// `TaskClock`: where a creature's active time stands.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Clock {
    /// A clock for another attempt is stale and restarts.
    pub attempt: u32,
    /// When the attempt started.
    pub started_at: i64,
    /// The queen's own allowance, 0 for none.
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

/// The keeper's spend caps in micro-dollars (`SpendCaps`); a missing cap is none.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Caps {
    /// `runCostCapUsd`.
    pub run_cost_micros: Option<i64>,
    /// `hourlySpendCapUsd`.
    pub hourly_micros: Option<i64>,
}

/// What the run and the last hour have cost, as Kotlin sums them (`knownCostUsd`, `hourlySpend`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Spend {
    /// The run's known cost.
    pub run_known_micros: i64,
    /// Some of the run's usage was billed but could not be priced, and the keeper has not accepted that.
    pub run_unpriced: bool,
    /// The last hour's known cost across runs.
    pub hourly_known_micros: i64,
    /// Some of the last hour's usage was unpriced.
    pub hourly_unpriced: bool,
}

/// The run's dispatch limits (`WorkflowDefinition.concurrencyPolicy`) and the keeper's pause.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Config {
    /// `maxConcurrentTasks`.
    pub max_concurrent: u32,
    /// `perProviderLimits`.
    pub provider_limits: BTreeMap<String, u32>,
    /// The keeper has paused the hive: nothing new starts.
    pub paused: bool,
    /// A spend cap stopped the run: nothing new starts.
    pub spend_stopped: bool,
    /// The run's takeovers, when another role acts for roles' unstarted work: one for each Antagonist that has one.
    pub takeovers: Vec<Takeover>,
}

/// `RoleTakeover` as the budgets read it: the acting role (the Antagonist) does the host role's work that has not begun, under
/// its own total (`WorkflowEngine.roleTokenBudget`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Takeover {
    /// The role that acts.
    pub role: String,
    /// The role it took over (`hostRoleId`).
    pub host: String,
    /// `antagonistTokenCeiling`; `None` leaves the acting role on its own budget.
    pub ceiling: Option<u64>,
    /// `hostTokensSpentAtGrant`: what the host spends past this comes out of the ceiling.
    pub host_tokens_at_grant: u64,
    /// Which of the swarm's Antagonists took it: each brings its own budget once.
    pub seat: u32,
}

impl Default for Config {
    fn default() -> Self {
        Self {
            max_concurrent: u32::MAX,
            provider_limits: BTreeMap::new(),
            paused: false,
            spend_stopped: false,
            takeovers: Vec::new(),
        }
    }
}

/// What a task's definition says, as far as the machine reads it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Spec {
    /// `TaskDefinition.id`.
    pub id: String,
    /// `dependsOn`, without repeats.
    pub depends_on: Vec<String>,
    /// `condition`.
    pub condition: Condition,
    /// `executor is TaskExecutor.HumanApproval`.
    pub human_approval: bool,
    /// Kotlin has a veto on releasing this task (a repository mutation, an effectful step, a contract with inputs, a
    /// check-work wrap): the machine asks before it releases it.
    pub release_check: bool,
    /// What executes it.
    pub executor: Executor,
    /// `isEffectfulStep()`: it declares an effect, so a second dispatch after a restart is never made on its own.
    pub effectful: bool,
    /// The role whose token budget it counts against (`budgetRoleId`), empty for none.
    pub budget_role: String,
    /// The keeper's time limit for the creature.
    pub time_limit: TimeLimit,
    /// The step's declared token allowance, when it has one that is enforced (`stepTokenAllowance`).
    pub allowance: Option<u64>,
}

/// An artifact as the machine tracks it: its id, a key of its content (Kotlin sends a digest of text and uri, so
/// bodies never cross), and whether it is a later attempt's output kept beside one that passed.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Artifact {
    /// `ArtifactRef.id`.
    pub id: String,
    /// A key of `textContent` and `uri`; two artifacts with the same key are the same content.
    pub key: String,
    /// Marked `notPassed` (`ARTIFACT_NOT_PASSED_METADATA`).
    pub not_passed: bool,
}

/// What the machine knows of one task run.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Task {
    /// The task's id.
    pub id: String,
    /// `TaskRun.status`.
    pub status: RunStatus,
    /// `TaskRun.attempt`.
    pub attempt: u32,
    /// `blockingReason.code`, empty for none.
    pub code: String,
    /// `blockingReason.message`, empty for none. Kotlin owns the wording; the machine only carries it.
    pub message: String,
    /// In `undecidedFailures`: just marked Failed, the failure policy has not run.
    pub undecided_failure: bool,
    /// `assignedRoleId`, empty for none.
    pub role: String,
    /// Tokens the task has used over every attempt (`usage.totalTokens`).
    pub tokens: u64,
    /// `heldAttempts`.
    pub held_attempts: u32,
    /// The task's artifacts, in order.
    pub artifacts: Vec<Artifact>,
    /// `timedOutAttempts`.
    pub timed_out_attempts: u32,
    /// `assignedProviderId`, empty for none.
    pub provider: String,
    /// `providerRunId`, empty for none.
    pub provider_run: String,
    /// `retryNotBefore`.
    pub retry_not_before: Option<i64>,
    /// What the task is expected to spend before it reports usage (the estimate of its input).
    pub estimate: u64,
    /// `externalRunId`, empty for none: a system executor's remote run.
    pub external_run: String,
    /// Its executor integration is not available in this runtime.
    pub unavailable: bool,
    /// The creature's clock, when it has one.
    pub clock: Option<Clock>,
    /// The last sign of life Kotlin saw from the session, when it shows one.
    pub progress_at: Option<i64>,
    /// The queen's own allowance for a creature with no clock for this attempt.
    pub auto_millis: i64,
    /// The queen's own hard stop for it.
    pub auto_hard_millis: i64,
    /// The creature waits on the keeper for a reason the machine cannot see (a nested approval, a question).
    pub awaits: bool,
}

/// One task's run and definition together, in run order.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Entry {
    /// The run state.
    pub task: Task,
    /// The definition facts.
    pub spec: Spec,
}

/// An input to a step.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Input {
    /// The clock. The machine never reads one. A tick begins a new cycle: a vetoed release, and a start refused at
    /// `Prepared` or `Drafted`, may be asked about again.
    Tick {
        /// Epoch milliseconds.
        now: i64,
    },
    /// What Kotlin knows about a working creature's clock this cycle.
    Clock {
        /// The task.
        task: String,
        /// The last sign of life from its session, when it shows one.
        progress_at: Option<i64>,
        /// The queen's own allowance if it needs a new clock.
        auto_millis: i64,
        /// The queen's own hard stop.
        auto_hard_millis: i64,
        /// It waits on the keeper for a reason the machine cannot see.
        awaits: bool,
    },
    /// The spend caps and what has been spent (`SpendCaps`, `knownCostUsd`, `hourlySpend`).
    Spending {
        /// The caps.
        caps: Caps,
        /// The spend.
        spend: Spend,
    },
    /// A system executor's integration became available or unavailable in this runtime.
    Availability {
        /// The task.
        task: String,
        /// Whether its integration is available.
        available: bool,
    },
    /// An integration's answer to a `DispatchExecutor` or `PollExecutor` effect (`TaskExecutorExecution`): the status it
    /// reports and the remote run it started or is following.
    ExecutorObserved {
        /// The task.
        task: String,
        /// The reported status; an unchanged one reports nothing new.
        status: RunStatus,
        /// The remote run id, when it has one.
        external_run: Option<String>,
    },
    /// The keeper paused or resumed the hive, or a spend cap stopped or released the run.
    Flags {
        /// Paused.
        paused: bool,
        /// Stopped by a spend cap.
        spend_stopped: bool,
    },
    /// Kotlin's answer to a `Prepare` effect: the provider the gateway chose, what the task is expected to spend, and
    /// whether it is held at a plan gate (its plan is drafted first).
    Prepared {
        /// The task.
        task: String,
        /// The provider chosen.
        provider: String,
        /// The estimate of the task's input tokens.
        estimate: u64,
        /// Held at a plan gate.
        plan_gate: bool,
    },
    /// A `DraftPlan` finished. `plan`: a plan was drafted and the task is held for the keeper; otherwise the provider plans
    /// inside its own run and the task starts if a slot and its provider's limit allow.
    Drafted {
        /// The task.
        task: String,
        /// What the draft spent.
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
    /// Kotlin cannot prepare the task for a start (its role is missing or disabled, or the task is gone from the
    /// definition): the answer to a `Prepare` that fails the task before it starts, with no retry. The slot is given back.
    PrepareFailed {
        /// The task.
        task: String,
    },
    /// A `StartSession` was refused by the provider.
    Refused {
        /// The task.
        task: String,
    },
    /// A keeper command or a decided gate (`WorkflowEngine`'s `approvePlanGate`, `resolveEscalation`, `escalateTimedOut`,
    /// `escalateOutcomeUncertain`, `completeHumanApprovalTask`, `cancelWorkflow`).
    Keeper(Command),
    /// What the five gateway reads returned for one task, plus Kotlin's verdict on the output (`WorkflowEngine.reconcile`).
    Reconcile(Observation),
    /// A role's token budget changed (`None`: no budget).
    RoleBudget {
        /// The role.
        role: String,
        /// The budget.
        budget: Option<u64>,
    },
    /// What a session spent between the last poll and the stop the machine asked for (`CancelSession`).
    Stopped {
        /// The task.
        task: String,
        /// The usage the stopped session reported, when it reported any.
        tokens: Option<u64>,
        /// The provider refused to stop the session (`cancelFailure`): its words. Its usage is then not read.
        refusal: Option<String>,
    },
    /// A task's failure is marked, its policy not yet run: for what waits on it, it is still working.
    Undecided {
        /// The task.
        task: String,
    },
    /// The failure policy has run for the task.
    Decided {
        /// The task.
        task: String,
    },
    /// A session was observed in `status` (Kotlin's mapping of the gateway's status). A change the transition table
    /// does not allow is ignored, as `WorkflowEngine.reconcile` keeps the task's status then.
    Observed {
        /// The task.
        task: String,
        /// The mapped status.
        status: RunStatus,
    },
    /// Kotlin's answer to a `CheckRelease` effect: no veto, release the task.
    Release {
        /// The task.
        task: String,
    },
    /// Kotlin's answer to a `CheckRelease` effect: it vetoes. `cancel` is a policy denial (the task is Cancelled); otherwise
    /// the task stays Blocked with the code and message, and is not asked about again until the next tick.
    Veto {
        /// The task.
        task: String,
        /// The blocking code.
        code: String,
        /// The blocking message (Kotlin's wording).
        message: String,
        /// Cancel the task.
        cancel: bool,
    },
}

/// A keeper command or a gate decision.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Command {
    /// `approvePlanGate`: the plan is approved. `engine_plan_gate` is `isHeldAtEnginePlanGate` (no provider run exists yet,
    /// so the task becomes dispatchable) rather than the provider's own plan (the task runs).
    ApprovePlanGate {
        /// The task.
        task: String,
        /// Held at the engine's plan gate.
        engine_plan_gate: bool,
    },
    /// `resolveEscalation`: the keeper chose retry (`approved`) or stop.
    ResolveEscalation {
        /// The task.
        task: String,
        /// Retry it.
        approved: bool,
    },
    /// `escalateTimedOut`: a creature that took too long twice goes to the keeper.
    EscalateTimedOut {
        /// The task.
        task: String,
        /// Why, in Kotlin's words.
        reason: String,
    },
    /// `escalateOutcomeUncertain`: an effect may or may not have happened; the keeper decides.
    EscalateOutcomeUncertain {
        /// The task.
        task: String,
        /// Why, in Kotlin's words.
        reason: String,
    },
    /// `completeHumanApprovalTask`: the person decided a human-approval step.
    CompleteHumanApproval {
        /// The task.
        task: String,
    },
    /// `cancelWorkflow`: every unfinished task is Cancelled.
    Cancel,
    /// `setKeeperPause(true)`: nothing new starts. A finished run is left alone.
    Pause,
    /// `setKeeperPause(false)`.
    Resume,
    /// `liftSpendPause`: every parked task returns to the state it was stopped in, a task whose session was cancelled for the
    /// stop starts again as a new attempt. A run no spend cap stopped, or a finished one, is left alone.
    LiftSpend {
        /// What each parked task goes back to (`PausedTaskSnapshot`).
        restores: Vec<Restore>,
    },
    /// `WorkflowRuntimeCoordinator.rewind`: the tasks Kotlin chose (`TaskRerunPlanner.rerunSet`, without those never started)
    /// start again as a new attempt, each as `WorkflowRunFactory.create` builds it; the rest of the run is untouched.
    Rewind {
        /// The tasks, with the fresh state Kotlin built for each.
        fresh: Vec<Fresh>,
    },
}

/// Where one parked task goes back to when a spend stop is lifted (`PausedTaskSnapshot`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Restore {
    /// The task.
    pub task: String,
    /// The status it was stopped in.
    pub status: RunStatus,
    /// Its blocking code then, empty for none.
    pub code: String,
    /// Its blocking message then.
    pub message: String,
    /// Its session was cancelled for the stop: it resumes as a new attempt (`resumeAsRetry`).
    pub resume_as_retry: bool,
}

/// One task as `WorkflowRunFactory.create` builds it for a rewind.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Fresh {
    /// The task.
    pub task: String,
    /// Ready, or Blocked on its dependencies or a missing input.
    pub status: RunStatus,
    /// Its blocking code, empty for none.
    pub code: String,
    /// Its blocking message.
    pub message: String,
    /// `assignedRoleId`, empty for none.
    pub role: String,
    /// What the session that was stopped for the rewind spent after the last poll; it joins the task's record.
    pub stopped_tokens: u64,
}

/// The session's status as the gateway reports it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SessionStatus {
    /// `ManagedSessionStatus.Planning`.
    Planning,
    /// `AwaitingApproval`.
    AwaitingApproval,
    /// `Running`.
    Running,
    /// `Completed`.
    Completed,
    /// `Failed`.
    Failed,
    /// `Unknown`: the task keeps its status.
    Unknown,
}

/// Kotlin's verdict on a finished session's output (it reads artifact bodies, so it decides; section 4.6).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Verdict {
    /// Nothing wrong.
    Pass,
    /// A gate whose artifact turns the work back (`GATE_VERDICT_BLOCKED`).
    GateTurnedBack,
    /// The step's contract is violated (`OUTPUT_CONTRACT_VIOLATION`).
    ContractViolated,
    /// A compiled output check rejects it (`TASK_OUTPUT_REJECTED`); also journals `VerificationFailed`.
    Rejected,
}

/// What one session reported this cycle.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Observation {
    /// The task.
    pub task: String,
    /// The status the gateway reported.
    pub status: SessionStatus,
    /// Kotlin's verdict on the output.
    pub verdict: Verdict,
    /// Kotlin's wording for the verdict's blocking message.
    pub message: String,
    /// What the session spent since the last report, when it reported any (input plus output tokens).
    pub usage: Option<u64>,
    /// The artifacts the session handed back, with their ids.
    pub artifacts: Vec<Artifact>,
}

/// Why a task goes to the keeper as escalated.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Escalation {
    /// An effect may or may not have happened. Kotlin words it.
    OutcomeUncertain,
    /// The words Kotlin sent in with the command that escalated it.
    Given(String),
}

/// What the keeper has to decide.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Decision {
    /// The step is a person's.
    HumanApproval,
    /// A drafted plan waits.
    PlanGate,
    /// The task was escalated.
    Escalated(Escalation),
}

/// Which report a `ProviderUsageRecorded` stands for.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum UsageReport {
    /// What a session under way reported when it was polled.
    Observed,
    /// What a stopped session spent after the stop.
    Stopped,
}

/// A journal entry the machine asks Kotlin to append, in decision order. A variant is named as Kotlin names its
/// `WorkflowEvent` and carries what Kotlin cannot recover from the task alone. What Kotlin already holds by task (the
/// definition's executor and role, the session handle, the usage report it sent in) is not repeated here.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Event {
    /// Every task ended well.
    WorkflowCompleted,
    /// The run was cancelled, or every task of it was.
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
    /// The keeper rejected the task's escalation. (Other failures are journalled by Kotlin's failure path.)
    TaskFailed {
        /// The task.
        task: String,
    },
    /// The keeper has something to decide.
    HumanDecisionRequired {
        /// The task.
        task: String,
        /// What.
        decision: Decision,
    },
    /// A task was handed to the keeper.
    TaskEscalated {
        /// The task.
        task: String,
        /// Why.
        why: Escalation,
    },
    /// A session started: the role that acts.
    AgentAssigned {
        /// The task.
        task: String,
        /// The acting role (`roleId`).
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
    /// A session reported usage, which Kotlin holds.
    ProviderUsageRecorded {
        /// The task.
        task: String,
        /// Which report.
        report: UsageReport,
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
        /// Its id, which Kotlin finds in the observation it sent.
        artifact: String,
    },
    /// A provider refused to stop a session.
    ExternalRunCancelFailed {
        /// The task.
        task: String,
        /// The provider's run id (`externalRunId`).
        run_id: String,
        /// The provider's words.
        reason: String,
    },
}

/// Why the machine stops a session.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum StopCause {
    /// It worked past its hard stop.
    Deadline,
    /// Its role has spent its token budget.
    RoleBudget,
    /// It has used its step's whole token allowance.
    Allowance,
}

/// The spend cap that was reached.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SpendCap {
    /// The run's known cost reached the run's cap.
    RunCost,
    /// Some of the run's usage has no price, so it cannot be held to the run's cap.
    RunCostUnknown,
    /// The last hour's cost reached the hourly cap, or some of it has no price.
    Hourly,
}

/// Something the outside world is asked to do.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Effect {
    /// Choose a provider for the task and build its request; answered by `Prepared` or `PrepareFailed`.
    Prepare {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
    },
    /// Draft the task's plan; answered by `Drafted` or `DraftFailed`.
    DraftPlan {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
        /// The provider chosen.
        provider: String,
    },
    /// Start the task's session; answered by `Started` or `Refused`.
    StartSession {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
        /// The provider chosen.
        provider: String,
        /// It starts as a planning session (its plan was not drafted by the engine).
        planning: bool,
    },
    /// Stop the task's session; its last usage or the refusal comes back as `Stopped`.
    CancelSession {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
        /// Why.
        why: StopCause,
    },
    /// Say whether the task may be released; answered by `Release` or `Veto`.
    CheckRelease {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
        /// A person's approval upstream of it was granted.
        granted: bool,
    },
    /// Start the task on its integration; answered by `ExecutorObserved`.
    DispatchExecutor {
        /// The task.
        task: String,
        /// The attempt.
        attempt: u32,
    },
    /// Ask the task's integration how it stands; answered by `ExecutorObserved`.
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
    /// A spend cap was reached: pause the run.
    SpendStop(SpendCap),
}

/// What changed on one task: only the fields that changed.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Delta {
    /// The task.
    pub task: String,
    /// New status.
    pub status: Option<RunStatus>,
    /// New blocking code (empty clears it).
    pub code: Option<String>,
    /// New blocking message.
    pub message: Option<String>,
    /// New attempt.
    pub attempt: Option<u32>,
    /// New held attempts.
    pub held_attempts: Option<u32>,
    /// New token total.
    pub tokens: Option<u64>,
    /// New provider.
    pub provider: Option<String>,
    /// New provider run.
    pub provider_run: Option<String>,
    /// New external run.
    pub external_run: Option<String>,
    /// The creature's clock, when it changed.
    pub clock: Option<Option<Clock>>,
    /// New timed-out attempts.
    pub timed_out_attempts: Option<u32>,
    /// The artifact ids now, in order, when they changed.
    pub artifact_ids: Option<Vec<String>>,
}

/// What a step answers.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct StepOutput {
    /// Changed tasks, in run order.
    pub deltas: Vec<Delta>,
    /// The run's new status, when it changed.
    pub run_status: Option<WorkflowStatus>,
    /// Journal entries, in decision order.
    pub events: Vec<Event>,
    /// Effects asked.
    pub effects: Vec<Effect>,
    /// Whether the run changed, so Kotlin writes it.
    pub persist: bool,
}

/// A refused step.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum RunError {
    /// `TaskRunTransitions.requireAllowed` would throw.
    IllegalTransition {
        /// From.
        from: RunStatus,
        /// To.
        to: RunStatus,
    },
    /// An input named a task the run does not have.
    UnknownTask(String),
    /// An answer for a question that was not asked.
    NotPending(String),
    /// A command on a run that already ended (`Workflow ... is already ...`).
    RunFinished,
    /// `completeHumanApprovalTask` on a task that is not a human-approval step.
    NotHumanApproval(String),
}

/// The question a task waits on an answer to. A task waits on one at a time, so an answer to a question that another has
/// replaced is `NotPending`.
#[derive(Clone, Debug, PartialEq, Eq)]
enum Waiting {
    /// `CheckRelease`.
    Release,
    /// `Prepare`.
    Prepare,
    /// `DraftPlan`.
    Draft {
        /// The provider that drafts.
        provider: String,
    },
    /// `StartSession`.
    Start {
        /// The provider that starts it.
        provider: String,
        /// It starts as a planning session.
        planning: bool,
    },
    /// `DispatchExecutor`.
    Dispatch,
    /// `PollExecutor`.
    Poll,
}

impl Waiting {
    /// The provider whose session it is about to hold, for a draft or a start.
    fn provider(&self) -> Option<&str> {
        match self {
            Self::Draft { provider } | Self::Start { provider, .. } => Some(provider),
            Self::Release | Self::Prepare | Self::Dispatch | Self::Poll => None,
        }
    }

    /// Whether it takes one of the run's session slots.
    fn takes_slot(&self) -> bool {
        matches!(self, Self::Prepare) || self.provider().is_some()
    }
}

/// What the machine keeps of one task beside its state.
#[derive(Clone, Debug, Default)]
struct Mark {
    /// The question that has not been answered.
    waiting: Option<Waiting>,
    /// Kotlin vetoed it without cancelling since the last tick: not asked about again, or settling would ask and be vetoed
    /// forever.
    vetoed: bool,
    /// Its start was refused since the last tick (its role's reservation or its provider's limit): dispatch passes over it,
    /// so it does not take the slot from the ones behind it.
    refused: bool,
    /// It failed in this step: its failure policy has not run.
    just_failed: bool,
}

/// What applying inputs can change, kept while a step that can be refused applies its own.
#[derive(Debug)]
struct Saved {
    status: WorkflowStatus,
    now: i64,
    paused: bool,
    spend_stopped: bool,
    caps: Caps,
    spend: Spend,
    tripped: bool,
    budgets: BTreeMap<String, u64>,
    tasks: Vec<Task>,
    marks: Vec<Mark>,
    unsettled: bool,
}

/// What has changed in the run since the machine was last opened over it: what [`RunMachine::reopen`] takes.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Reopen {
    /// The run's status now.
    pub status: WorkflowStatus,
    /// The tasks whose facts differ from the ones the machine was last given; the others are as they were given.
    pub changed: Vec<Entry>,
    /// The run's limits and pause now.
    pub config: Config,
    /// Every role's token budget now; a role left out has none.
    pub budgets: BTreeMap<String, u64>,
}

/// The machine of one run.
#[derive(Clone, Debug)]
pub struct RunMachine {
    /// The tasks as the caller last gave them, in run order: what [`RunMachine::reopen`] starts from.
    given: Vec<Entry>,
    status: WorkflowStatus,
    entries: Vec<Entry>,
    now: i64,
    /// The run's limits and pause.
    config: Config,
    /// The spend caps.
    caps: Caps,
    /// The latest spend facts.
    spend: Spend,
    /// A spend cap has already been reported.
    tripped: bool,
    /// What the machine keeps of each task beside its state, in run order.
    marks: Vec<Mark>,
    /// Effects asked while inputs were applied.
    asked: Vec<Effect>,
    /// Role token budgets; a role not in the map has none.
    budgets: BTreeMap<String, u64>,
    /// Journal entries of the step in progress.
    events: Vec<Event>,
    /// What the last step reported of each task, in run order: a step's deltas are what differs from it.
    reported: Vec<Reported>,
    /// The run's status as the last step reported it.
    reported_status: WorkflowStatus,
    /// The run as settling reads it, in run order: the definitions are copied once, at `open`, and only the run states are
    /// brought up to date. While none of them changes, settling would find the same, so it is not run again.
    graph: Vec<RunTask>,
    /// Settling has to run although no run state changed: a question was answered, or a veto ran out.
    unsettled: bool,
    /// A buffer the run's status is derived from, kept so a step builds none.
    facts: Vec<TaskFact>,
}

/// The part of a task a delta can report, as the last step left it.
#[derive(Clone, Debug)]
struct Reported {
    status: RunStatus,
    code: String,
    message: String,
    attempt: u32,
    held_attempts: u32,
    timed_out_attempts: u32,
    clock: Option<Clock>,
    external_run: String,
    provider: String,
    provider_run: String,
    tokens: u64,
    artifacts: Vec<Artifact>,
}

impl Reported {
    fn of(t: &Task) -> Self {
        Self {
            status: t.status,
            code: t.code.clone(),
            message: t.message.clone(),
            attempt: t.attempt,
            held_attempts: t.held_attempts,
            timed_out_attempts: t.timed_out_attempts,
            clock: t.clock,
            external_run: t.external_run.clone(),
            provider: t.provider.clone(),
            provider_run: t.provider_run.clone(),
            tokens: t.tokens,
            artifacts: t.artifacts.clone(),
        }
    }
}

impl RunMachine {
    /// Opens a machine over a run held as flat facts, in run order.
    pub fn open(status: WorkflowStatus, entries: Vec<Entry>) -> Self {
        Self {
            status,
            reported_status: status,
            reported: entries.iter().map(|e| Reported::of(&e.task)).collect(),
            marks: vec![Mark::default(); entries.len()],
            graph: entries
                .iter()
                .map(|e| RunTask {
                    id: e.task.id.clone(),
                    run: None,
                    definition: Some(Definition {
                        depends_on: e.spec.depends_on.clone(),
                        condition: e.spec.condition.clone(),
                        human_approval: e.spec.human_approval,
                    }),
                })
                .collect(),
            unsettled: false,
            facts: Vec::new(),
            given: entries.clone(),
            entries,
            now: 0,
            config: Config::default(),
            caps: Caps::default(),
            spend: Spend::default(),
            tripped: false,
            asked: Vec::new(),
            budgets: BTreeMap::new(),
            events: Vec::new(),
        }
    }

    /// Opens a machine with the run's dispatch limits.
    pub fn open_with(status: WorkflowStatus, entries: Vec<Entry>, config: Config) -> Self {
        let mut machine = Self::open(status, entries);
        machine.config = config;
        machine
    }

    /// Makes this the machine that [`open_with`](Self::open_with) would give over the run as it is now. The run is the
    /// caller's, and it changes between passes (a keeper's command, a gate, an edit, what the caller did with a step's
    /// answer), so nothing a step decided is kept: only the facts that did not change are, and need not be sent again.
    ///
    /// The set of tasks and their order are fixed for a machine's life. A changed task the run does not have is refused, and
    /// nothing is changed then.
    pub fn reopen(&mut self, run: Reopen) -> Result<(), RunError> {
        let at = run
            .changed
            .iter()
            .map(|entry| self.index(&entry.task.id))
            .collect::<Result<Vec<_>, _>>()?;
        let mut given = std::mem::take(&mut self.given);
        for (at, entry) in at.into_iter().zip(run.changed) {
            given[at] = entry;
        }
        *self = Self::open_with(run.status, given, run.config);
        self.budgets = run.budgets;
        Ok(())
    }

    /// Records `role`'s token budget without stepping: what a machine is opened with.
    pub fn set_role_budget(&mut self, role: String, budget: u64) {
        self.budgets.insert(role, budget);
    }

    /// The run's status.
    pub fn status(&self) -> WorkflowStatus {
        self.status
    }

    /// The tasks, in run order.
    pub fn entries(&self) -> &[Entry] {
        &self.entries
    }

    /// The last clock the machine was given.
    pub fn now(&self) -> i64 {
        self.now
    }

    /// Advances the run by `inputs`, then settles to a fixed point: blocked tasks are released or skipped as their
    /// dependencies settle, and the run's status is derived. Atomic: a refused input leaves the machine as it was.
    ///
    /// Only applying the inputs can be refused, so what they can change is kept until they are in and the passes run in place.
    /// Inputs that are all facts about a task that exists (the clock, spend, flags, a role's budget, availability) cannot be
    /// refused, and nothing is kept for them.
    pub fn step(&mut self, inputs: &[Input]) -> Result<StepOutput, RunError> {
        self.step_passes(inputs, passes::ALL)
    }

    /// [`step`](Self::step) running only the passes in `selected` (a mask of [`passes`] bits). The inputs are always applied
    /// and the run's status is always derived; what is left out is left to a later step, so Kotlin can move its own loop onto
    /// the machine one pass at a time (docs/RUST-ENGINE-RUNLOOP.md, default 48).
    pub fn step_passes(&mut self, inputs: &[Input], selected: u32) -> Result<StepOutput, RunError> {
        let saved = (!inputs.iter().all(|input| self.is_fact(input))).then(|| self.save());
        self.events.clear();
        self.asked.clear();
        for mark in &mut self.marks {
            mark.just_failed = false;
        }
        let live = !self.status.is_terminal();
        if let Err(refused) = inputs.iter().try_for_each(|input| self.apply(input, live)) {
            if let Some(saved) = saved {
                self.restore(saved);
            }
            return Err(refused);
        }
        Ok(self.run_passes(live, selected))
    }

    fn save(&self) -> Saved {
        Saved {
            status: self.status,
            now: self.now,
            paused: self.config.paused,
            spend_stopped: self.config.spend_stopped,
            caps: self.caps,
            spend: self.spend,
            tripped: self.tripped,
            budgets: self.budgets.clone(),
            tasks: self.entries.iter().map(|e| e.task.clone()).collect(),
            marks: self.marks.clone(),
            unsettled: self.unsettled,
        }
    }

    fn restore(&mut self, saved: Saved) {
        // Every field, so one added to `Saved` cannot be forgotten here.
        let Saved {
            status,
            now,
            paused,
            spend_stopped,
            caps,
            spend,
            tripped,
            budgets,
            tasks,
            marks,
            unsettled,
        } = saved;
        self.status = status;
        self.now = now;
        self.config.paused = paused;
        self.config.spend_stopped = spend_stopped;
        self.caps = caps;
        self.spend = spend;
        self.tripped = tripped;
        self.budgets = budgets;
        for (entry, task) in self.entries.iter_mut().zip(tasks) {
            entry.task = task;
        }
        self.marks = marks;
        self.unsettled = unsettled;
        self.events.clear();
        self.asked.clear();
    }

    /// An input that cannot fail: the machine only records it.
    fn is_fact(&self, input: &Input) -> bool {
        match input {
            Input::Tick { .. }
            | Input::Spending { .. }
            | Input::Flags { .. }
            | Input::RoleBudget { .. } => true,
            Input::Clock { task, .. } | Input::Availability { task, .. } => {
                self.entries.iter().any(|e| e.task.id == *task)
            }
            _ => false,
        }
    }

    /// The part of a step that cannot be refused: the passes in `selected`, then the run's status and what changed. `live`:
    /// the run had not ended when the step began.
    fn run_passes(&mut self, live: bool, selected: u32) -> StepOutput {
        let on = |pass: u32| selected & pass != 0;
        let mut effects = std::mem::take(&mut self.asked);
        if live && on(passes::BUDGET_HOLDS) {
            self.release_budget_holds();
        }
        if on(passes::STOPS) {
            self.stop_over_budget(&mut effects);
            self.stop_over_allowance(&mut effects);
        }
        if live && on(passes::DEADLINES) {
            self.deadlines(&mut effects);
        }
        if live && on(passes::SPEND) {
            self.spend_breaker(&mut effects);
        }
        for (entry, mark) in self.entries.iter_mut().zip(&self.marks) {
            if mark.just_failed && entry.task.status == RunStatus::Failed {
                entry.task.undecided_failure = true;
            }
        }
        if on(passes::SETTLE) {
            self.settle(&mut effects);
        }
        // One walk over the tasks, so what is asked comes in the run's own order whichever of the two asks it.
        for at in 0..self.entries.len() {
            if live && on(passes::AVAILABILITY) {
                self.executor_availability(at, &mut effects);
            }
            if live && on(passes::SYSTEM) {
                self.system_executor(at, &mut effects);
            }
        }
        if live && on(passes::DISPATCH) && !self.config.paused && !self.config.spend_stopped {
            self.dispatch(&mut effects);
        }
        let mut facts = std::mem::take(&mut self.facts);
        facts.clear();
        facts.extend(self.entries.iter().map(|e| TaskFact {
            status: e.task.status,
            optional_skipped: e.task.code == OPTIONAL_STEP_SKIPPED,
        }));
        let status = status::derive(self.status, &facts);
        self.facts = facts;
        if status != self.status {
            match status {
                WorkflowStatus::Completed => self.events.push(Event::WorkflowCompleted),
                WorkflowStatus::Cancelled => self.events.push(Event::WorkflowCancelled),
                _ => {}
            }
        }
        self.status = status;
        let mut out = self.report();
        out.effects = effects;
        out.events = std::mem::take(&mut self.events);
        out
    }

    /// Takes the answer to the question `which` picks from the task at `at`; one that was not asked is refused.
    fn answered<T>(
        &mut self,
        at: usize,
        which: impl FnOnce(&Waiting) -> Option<T>,
    ) -> Result<T, RunError> {
        let mark = &mut self.marks[at];
        let Some(asked) = mark.waiting.as_ref().and_then(which) else {
            return Err(RunError::NotPending(self.entries[at].task.id.clone()));
        };
        mark.waiting = None;
        self.unsettled = true;
        Ok(asked)
    }

    fn index(&self, task: &str) -> Result<usize, RunError> {
        self.entries
            .iter()
            .position(|e| e.task.id == task)
            .ok_or_else(|| RunError::UnknownTask(task.to_owned()))
    }

    fn apply(&mut self, input: &Input, live: bool) -> Result<(), RunError> {
        match input {
            Input::Keeper(command) => self.keeper(command)?,
            Input::Clock {
                task,
                progress_at,
                auto_millis,
                auto_hard_millis,
                awaits,
            } => {
                let at = self.index(task)?;
                let t = &mut self.entries[at].task;
                t.progress_at = *progress_at;
                t.auto_millis = *auto_millis;
                t.auto_hard_millis = *auto_hard_millis;
                t.awaits = *awaits;
            }
            Input::Spending { caps, spend } => {
                self.caps = *caps;
                self.spend = *spend;
            }
            Input::Availability { task, available } => {
                let at = self.index(task)?;
                self.entries[at].task.unavailable = !*available;
            }
            Input::ExecutorObserved {
                task,
                status,
                external_run,
            } => self.executor_observed(task, *status, external_run.as_deref())?,
            Input::Flags {
                paused,
                spend_stopped,
            } => {
                self.config.paused = *paused;
                self.config.spend_stopped = *spend_stopped;
                if !*spend_stopped {
                    self.tripped = false;
                }
            }
            Input::Prepared {
                task,
                provider,
                estimate,
                plan_gate,
            } => self.prepared(task, provider, *estimate, *plan_gate)?,
            Input::Drafted { task, tokens, plan } => self.drafted(task, *tokens, *plan)?,
            Input::DraftFailed { task, tokens } => {
                let at = self.index(task)?;
                self.answered(at, |w| matches!(w, Waiting::Draft { .. }).then_some(()))?;
                self.entries[at].task.tokens += tokens.unwrap_or(0);
                self.fail_before_start(at)?;
            }
            Input::Started {
                task,
                provider,
                provider_run,
            } => self.started(task, provider, provider_run)?,
            Input::PrepareFailed { task } => {
                let at = self.index(task)?;
                self.answered(at, |w| (*w == Waiting::Prepare).then_some(()))?;
                self.fail_before_start(at)?;
            }
            Input::Refused { task } => {
                let at = self.index(task)?;
                self.answered(at, |w| matches!(w, Waiting::Start { .. }).then_some(()))?;
                self.fail_before_start(at)?;
            }
            Input::Reconcile(obs) => {
                self.index(&obs.task)?;
                if live {
                    self.reconcile(obs);
                }
            }
            Input::RoleBudget { role, budget } => match budget {
                Some(b) => {
                    self.budgets.insert(role.clone(), *b);
                }
                None => {
                    self.budgets.remove(role);
                }
            },
            Input::Stopped {
                task,
                tokens,
                refusal,
            } => {
                let at = self.index(task)?;
                if let Some(reason) = refusal {
                    self.events.push(Event::ExternalRunCancelFailed {
                        task: task.clone(),
                        run_id: self.entries[at].task.provider_run.clone(),
                        reason: reason.clone(),
                    });
                } else if let Some(t) = tokens {
                    self.entries[at].task.tokens += t;
                    self.events.push(Event::ProviderUsageRecorded {
                        task: task.clone(),
                        report: UsageReport::Stopped,
                    });
                }
            }
            Input::Tick { now } => {
                self.now = *now;
                for mark in &mut self.marks {
                    self.unsettled |= mark.vetoed;
                    mark.vetoed = false;
                    mark.refused = false;
                }
            }
            Input::Undecided { task } => {
                let at = self.index(task)?;
                self.entries[at].task.undecided_failure = true;
            }
            Input::Decided { task } => {
                let at = self.index(task)?;
                self.entries[at].task.undecided_failure = false;
            }
            Input::Observed { task, status } => {
                let at = self.index(task)?;
                let t = &mut self.entries[at].task;
                if *status != t.status && can_transition(t.status, *status) {
                    t.status = *status;
                    t.undecided_failure = false;
                }
            }
            Input::Release { task } => {
                let at = self.index(task)?;
                self.answered(at, |w| (*w == Waiting::Release).then_some(()))?;
                let t = &mut self.entries[at].task;
                t.status = RunStatus::Ready;
                t.code.clear();
                t.message.clear();
            }
            Input::Veto {
                task,
                code,
                message,
                cancel,
            } => {
                let at = self.index(task)?;
                self.answered(at, |w| (*w == Waiting::Release).then_some(()))?;
                let t = &mut self.entries[at].task;
                if *cancel {
                    t.status = RunStatus::Cancelled;
                } else {
                    self.marks[at].vetoed = true;
                }
                t.code.clone_from(code);
                t.message.clone_from(message);
            }
        }
        Ok(())
    }

    /// An integration's answer (`applyExecution`): the status moves if the table allows, a finished task journals its end, a
    /// failure waits for the failure policy.
    fn executor_observed(
        &mut self,
        task: &str,
        status: RunStatus,
        external_run: Option<&str>,
    ) -> Result<(), RunError> {
        let at = self.index(task)?;
        self.answered(at, |w| {
            matches!(w, Waiting::Dispatch | Waiting::Poll).then_some(())
        })?;
        let previous = self.entries[at].task.status;
        if status != previous {
            self.move_to(at, status)?;
        }
        let t = &mut self.entries[at].task;
        if let Some(run) = external_run {
            t.external_run = run.to_owned();
        }
        if status == RunStatus::Completed && previous != RunStatus::Completed {
            self.events.push(Event::TaskCompleted {
                task: task.to_owned(),
            });
        }
        if status == RunStatus::Failed && previous != RunStatus::Failed {
            self.marks[at].just_failed = true;
        }
        Ok(())
    }

    /// A system task parked because its integration was gone goes on once it is back; one whose integration is gone is
    /// parked, or goes to the keeper when its effect may already have happened: it declares one, or the record stops while it
    /// was being started.
    fn executor_availability(&mut self, at: usize, effects: &mut Vec<Effect>) {
        if self.entries[at].spec.executor != Executor::System {
            return;
        }
        let t = &self.entries[at].task;
        if t.status == RunStatus::Blocked && t.code == EXECUTOR_UNAVAILABLE && !t.unavailable {
            let to = if t.external_run.is_empty() {
                RunStatus::Ready
            } else {
                RunStatus::Running
            };
            if self.move_to(at, to).is_ok() {
                let t = &mut self.entries[at].task;
                t.code.clear();
                t.message.clear();
            }
        }
        let t = &self.entries[at].task;
        let blockable = matches!(
            t.status,
            RunStatus::Ready | RunStatus::Retrying | RunStatus::Running | RunStatus::Verifying
        );
        if blockable && t.unavailable {
            let dispatched = matches!(t.status, RunStatus::Running | RunStatus::Verifying);
            let may_have_run = self.entries[at].spec.effectful || t.code == DISPATCH_IN_FLIGHT;
            if dispatched && t.external_run.is_empty() && may_have_run {
                if self.move_to(at, RunStatus::Escalated).is_ok() {
                    self.escalated(at, &Escalation::OutcomeUncertain);
                    let t = &mut self.entries[at].task;
                    set_reason(t, OUTCOME_UNCERTAIN, "");
                    effects.push(Effect::EnsureGate {
                        task: t.id.clone(),
                        attempt: t.attempt,
                    });
                }
            } else if self.move_to(at, RunStatus::Blocked).is_ok() {
                set_reason(&mut self.entries[at].task, EXECUTOR_UNAVAILABLE, "");
            }
        }
    }

    /// Asks for the dispatch or the poll a system task needs. A task whose status calls for the other question than the
    /// one it waits on is asked that one instead.
    fn system_executor(&mut self, at: usize, effects: &mut Vec<Effect>) {
        let t = &self.entries[at].task;
        if self.entries[at].spec.executor != Executor::System || t.unavailable {
            return;
        }
        let question = match t.status {
            RunStatus::Ready | RunStatus::Retrying if t.external_run.is_empty() => {
                Waiting::Dispatch
            }
            RunStatus::Running | RunStatus::Verifying => Waiting::Poll,
            _ => return,
        };
        let waiting = &mut self.marks[at].waiting;
        if waiting.as_ref() == Some(&question) {
            return;
        }
        let (task, attempt) = (t.id.clone(), t.attempt);
        effects.push(if question == Waiting::Dispatch {
            Effect::DispatchExecutor { task, attempt }
        } else {
            Effect::PollExecutor { task, attempt }
        });
        *waiting = Some(question);
    }

    /// `SpendCircuitBreakers.runCostTrip` and the hourly cap: reported once, then Kotlin pauses the run and sends `Flags`.
    fn spend_breaker(&mut self, effects: &mut Vec<Effect>) {
        if self.tripped || self.config.spend_stopped {
            return;
        }
        let Caps {
            run_cost_micros: run_cap,
            hourly_micros: hourly_cap,
        } = self.caps;
        let reached = if run_cap.is_some_and(|c| self.spend.run_known_micros >= c) {
            SpendCap::RunCost
        } else if run_cap.is_some() && self.spend.run_unpriced {
            SpendCap::RunCostUnknown
        } else if hourly_cap
            .is_some_and(|c| self.spend.hourly_unpriced || self.spend.hourly_known_micros >= c)
        {
            SpendCap::Hourly
        } else {
            return;
        };
        self.tripped = true;
        effects.push(Effect::SpendStop(reached));
    }

    /// Every working creature's clock is stepped, a soft point is marked once, a hard stop fails it.
    fn deadlines(&mut self, effects: &mut Vec<Effect>) {
        let now = self.now;
        for at in 0..self.entries.len() {
            if !STOPPABLE.contains(&self.entries[at].task.status) {
                continue;
            }
            let limit = self.entries[at].spec.time_limit;
            let t = &self.entries[at].task;
            let old = t
                .clock
                .filter(|c| c.attempt == t.attempt)
                .unwrap_or_else(|| begin(t.attempt, now, t.auto_millis, t.auto_hard_millis));
            let counting = !t.awaits && !self.config.paused && !self.config.spend_stopped;
            let progress = t.progress_at;
            let mut clock = step_clock(old, now, counting, progress);
            let (allowed, hard) = allowance(limit, &clock);
            let verdict = verdict(&clock, allowed, hard, now, counting, progress);
            let t = &mut self.entries[at].task;
            match verdict {
                Verdict2::Ok => {}
                Verdict2::Soft => {
                    clock.soft_at = Some(now);
                    effects.push(Effect::NoteSoftDeadline {
                        task: t.id.clone(),
                        attempt: t.attempt,
                    });
                }
                Verdict2::Hard => {
                    clock.active_at_end = Some(active(&clock, now));
                    t.status = RunStatus::Failed;
                    t.timed_out_attempts += 1;
                    self.marks[at].just_failed = true;
                    effects.push(Effect::CancelSession {
                        task: t.id.clone(),
                        attempt: t.attempt,
                        why: StopCause::Deadline,
                    });
                }
            }
            t.clock = Some(clock);
        }
    }

    fn active(status: RunStatus) -> bool {
        STOPPABLE.contains(&status)
    }

    /// Slots left: the concurrency limit less what is active and what is asked about or being started.
    fn free_slots(&self) -> u32 {
        let active = self
            .entries
            .iter()
            .filter(|e| Self::active(e.task.status))
            .count();
        let outstanding = self
            .marks
            .iter()
            .filter(|m| m.waiting.as_ref().is_some_and(Waiting::takes_slot))
            .count();
        self.config
            .max_concurrent
            .saturating_sub(u32::try_from(active + outstanding).unwrap_or(u32::MAX))
    }

    /// What `role`'s tasks under way that have reported no usage, or are being started, are expected to spend
    /// (`roleTokensInFlight`), leaving out the task at `except`.
    fn in_flight(&self, role: &str, except: usize) -> u64 {
        self.others(except)
            .filter(|(e, promised)| {
                self.budget_role(e) == role
                    && ((Self::active(e.task.status) && e.task.tokens == 0) || promised.is_some())
            })
            .map(|(e, _)| e.task.estimate)
            .sum()
    }

    /// Every task but the one at `except`, with the provider it is being drafted or started on.
    fn others(&self, except: usize) -> impl Iterator<Item = (&Entry, Option<&str>)> {
        self.entries
            .iter()
            .zip(&self.marks)
            .enumerate()
            .filter(move |(at, _)| *at != except)
            .map(|(_, (e, m))| (e, m.waiting.as_ref().and_then(Waiting::provider)))
    }

    /// Sessions under way or promised on `provider`, leaving out the task at `except`.
    fn provider_active(&self, provider: &str, except: usize) -> u32 {
        let sessions: usize = self
            .others(except)
            .map(|(e, promised)| {
                usize::from(Self::active(e.task.status) && e.task.provider == provider)
                    + usize::from(promised == Some(provider))
            })
            .sum();
        u32::try_from(sessions).unwrap_or(u32::MAX)
    }

    fn fail_before_start(&mut self, at: usize) -> Result<(), RunError> {
        self.move_to(at, RunStatus::Failed)?;
        self.marks[at].just_failed = true;
        Ok(())
    }

    fn prepared(
        &mut self,
        task: &str,
        provider: &str,
        estimate: u64,
        plan_gate: bool,
    ) -> Result<(), RunError> {
        let at = self.index(task)?;
        self.answered(at, |w| (*w == Waiting::Prepare).then_some(()))?;
        self.entries[at].task.estimate = estimate;
        let role = self.budget_role(&self.entries[at]).to_owned();
        if let Some(budget) = self.budget_of(&role).filter(|_| !role.is_empty()) {
            let reserved = self.in_flight(&role, at);
            if reserved > 0 && self.role_tokens(&role) + reserved + estimate > budget {
                self.marks[at].refused = true;
                return Ok(());
            }
        }
        let limit = self
            .config
            .provider_limits
            .get(provider)
            .copied()
            .unwrap_or(u32::MAX);
        if self.provider_active(provider, at) >= limit {
            self.marks[at].refused = true;
            return Ok(());
        }
        let attempt = self.entries[at].task.attempt;
        let provider = provider.to_owned();
        self.marks[at].waiting = Some(if plan_gate {
            self.asked.push(Effect::DraftPlan {
                task: task.to_owned(),
                attempt,
                provider: provider.clone(),
            });
            Waiting::Draft { provider }
        } else {
            self.asked.push(Effect::StartSession {
                task: task.to_owned(),
                attempt,
                provider: provider.clone(),
                planning: false,
            });
            Waiting::Start {
                provider,
                planning: false,
            }
        });
        Ok(())
    }

    fn drafted(&mut self, task: &str, tokens: Option<u64>, plan: bool) -> Result<(), RunError> {
        let at = self.index(task)?;
        let provider = self.answered(at, |w| match w {
            Waiting::Draft { provider } => Some(provider.clone()),
            _ => None,
        })?;
        self.entries[at].task.tokens += tokens.unwrap_or(0);
        if plan {
            self.move_to(at, RunStatus::AwaitingApproval)?;
            let t = &mut self.entries[at].task;
            t.provider = provider;
            t.provider_run.clear();
            t.code.clear();
            self.events.push(Event::HumanDecisionRequired {
                task: task.to_owned(),
                decision: Decision::PlanGate,
            });
        } else {
            let limit = self
                .config
                .provider_limits
                .get(&provider)
                .copied()
                .unwrap_or(u32::MAX);
            if self.free_slots() > 0 && self.provider_active(&provider, at) < limit {
                let attempt = self.entries[at].task.attempt;
                self.asked.push(Effect::StartSession {
                    task: task.to_owned(),
                    attempt,
                    provider: provider.clone(),
                    planning: true,
                });
                self.marks[at].waiting = Some(Waiting::Start {
                    provider,
                    planning: true,
                });
            } else {
                // Asked about again in this cycle, it would be drafted, and billed, again.
                self.marks[at].refused = true;
            }
        }
        Ok(())
    }

    fn started(&mut self, task: &str, provider: &str, provider_run: &str) -> Result<(), RunError> {
        let at = self.index(task)?;
        let planning = self.answered(at, |w| match w {
            Waiting::Start { planning, .. } => Some(*planning),
            _ => None,
        })?;
        // Read before the task begins: a takeover passes only work that has not.
        let role = self.budget_role(&self.entries[at]).to_owned();
        self.move_to(
            at,
            if planning {
                RunStatus::Planning
            } else {
                RunStatus::Running
            },
        )?;
        let t = &mut self.entries[at].task;
        t.provider = provider.to_owned();
        t.provider_run = provider_run.to_owned();
        t.role = role;
        t.code.clear();
        t.message.clear();
        if self.status != WorkflowStatus::AwaitingHuman {
            self.status = WorkflowStatus::Running;
        }
        let t = &self.entries[at].task;
        self.events.push(Event::AgentAssigned {
            task: task.to_owned(),
            role: t.role.clone(),
        });
        self.events.push(Event::ExecutorAssigned {
            task: task.to_owned(),
        });
        self.events.push(Event::TaskStarted {
            task: task.to_owned(),
            attempt: t.attempt,
        });
        Ok(())
    }

    /// `dispatchReadyTasks`' first phase: what starts, what parks and what is asked about, in the run's order.
    fn dispatch(&mut self, effects: &mut Vec<Effect>) {
        let mut slots = self.free_slots();
        for at in 0..self.entries.len() {
            if slots == 0 {
                break;
            }
            let t = &self.entries[at].task;
            let due = t.status == RunStatus::Ready
                || (t.status == RunStatus::Retrying && t.retry_not_before.unwrap_or(0) <= self.now);
            let mark = &self.marks[at];
            if !due || mark.refused || mark.waiting.as_ref().is_some_and(Waiting::takes_slot) {
                continue;
            }
            match self.entries[at].spec.executor {
                Executor::System | Executor::Other => {}
                Executor::HumanApproval => {
                    if self.move_to(at, RunStatus::AwaitingApproval).is_ok() {
                        let t = &mut self.entries[at].task;
                        t.code.clear();
                        self.events.push(Event::HumanDecisionRequired {
                            task: t.id.clone(),
                            decision: Decision::HumanApproval,
                        });
                    }
                }
                Executor::RoleAgent => {
                    let role = self.budget_role(&self.entries[at]).to_owned();
                    let spent = self.role_spent(&role);
                    if spent {
                        if self.move_to(at, RunStatus::Blocked).is_ok() {
                            let t = &mut self.entries[at].task;
                            t.role = role;
                            set_reason(t, ROLE_BUDGET_SPENT, "");
                        }
                    } else {
                        self.marks[at].waiting = Some(Waiting::Prepare);
                        let t = &self.entries[at].task;
                        effects.push(Effect::Prepare {
                            task: t.id.clone(),
                            attempt: t.attempt,
                        });
                        slots -= 1;
                    }
                }
            }
        }
    }

    fn require_live(&self) -> Result<(), RunError> {
        if self.status.is_terminal() {
            Err(RunError::RunFinished)
        } else {
            Ok(())
        }
    }

    /// Journals that the task at `at` went to the keeper as escalated, and leaves the run waiting for it.
    fn escalated(&mut self, at: usize, why: &Escalation) {
        let task = &self.entries[at].task.id;
        self.events.push(Event::HumanDecisionRequired {
            task: task.clone(),
            decision: Decision::Escalated(why.clone()),
        });
        self.events.push(Event::TaskEscalated {
            task: task.clone(),
            why: why.clone(),
        });
        self.status = WorkflowStatus::AwaitingHuman;
    }

    fn move_to(&mut self, at: usize, to: RunStatus) -> Result<(), RunError> {
        let from = self.entries[at].task.status;
        if !can_transition(from, to) {
            return Err(RunError::IllegalTransition { from, to });
        }
        self.entries[at].task.status = to;
        Ok(())
    }

    /// The keeper's commands and decided gates, each as the engine function of the same name does it.
    fn keeper(&mut self, command: &Command) -> Result<(), RunError> {
        match command {
            Command::ApprovePlanGate {
                task,
                engine_plan_gate,
            } => {
                self.require_live()?;
                let at = self.index(task)?;
                self.move_to(
                    at,
                    if *engine_plan_gate {
                        RunStatus::Ready
                    } else {
                        RunStatus::Running
                    },
                )?;
                let t = &mut self.entries[at].task;
                t.code.clear();
                if *engine_plan_gate {
                    t.message.clear();
                }
            }
            Command::ResolveEscalation { task, approved } => {
                self.require_live()?;
                let at = self.index(task)?;
                if *approved {
                    self.move_to(at, RunStatus::Retrying)?;
                    let t = &mut self.entries[at].task;
                    t.attempt += 1;
                    t.artifacts.clear();
                    t.code.clear();
                    t.message.clear();
                    t.timed_out_attempts = 0;
                    self.status = WorkflowStatus::Running;
                } else {
                    self.move_to(at, RunStatus::Failed)?;
                    self.events.push(Event::TaskFailed { task: task.clone() });
                    self.events.push(Event::WorkflowFailed);
                    self.status = WorkflowStatus::Failed;
                }
            }
            Command::EscalateTimedOut { task, reason } => {
                let at = self.index(task)?;
                self.move_to(at, RunStatus::Escalated)?;
                self.escalated(at, &Escalation::Given(reason.clone()));
            }
            Command::EscalateOutcomeUncertain { task, reason } => {
                let at = self.index(task)?;
                self.move_to(at, RunStatus::Escalated)?;
                self.escalated(at, &Escalation::Given(reason.clone()));
                set_reason(&mut self.entries[at].task, OUTCOME_UNCERTAIN, reason);
            }
            Command::CompleteHumanApproval { task } => {
                let at = self.index(task)?;
                if !self.entries[at].spec.human_approval {
                    return Err(RunError::NotHumanApproval(task.clone()));
                }
                self.require_live()?;
                if self.entries[at].task.status != RunStatus::AwaitingApproval {
                    self.move_to(at, RunStatus::Completed)?;
                }
                self.events
                    .push(Event::TaskCompleted { task: task.clone() });
                let t = &mut self.entries[at].task;
                t.status = RunStatus::Completed;
                t.code.clear();
            }
            Command::Pause | Command::Resume => {
                if !self.status.is_terminal() {
                    self.config.paused = matches!(command, Command::Pause);
                }
            }
            Command::LiftSpend { restores } => {
                if self.status.is_terminal() || !self.config.spend_stopped {
                    return Ok(());
                }
                for r in restores {
                    let at = self.index(&r.task)?;
                    let t = &mut self.entries[at].task;
                    if r.resume_as_retry {
                        t.status = RunStatus::Retrying;
                        t.attempt += 1;
                        t.held_attempts += 1;
                        t.provider.clear();
                        t.provider_run.clear();
                        t.external_run.clear();
                        t.code.clear();
                        t.message.clear();
                    } else {
                        t.status = r.status;
                        t.code.clone_from(&r.code);
                        t.message.clone_from(&r.message);
                    }
                }
                let all_done = !self.entries.is_empty()
                    && self
                        .entries
                        .iter()
                        .all(|e| e.task.status == RunStatus::Completed);
                let waiting = self.entries.iter().any(|e| {
                    matches!(
                        e.task.status,
                        RunStatus::AwaitingApproval | RunStatus::Escalated
                    )
                });
                self.status = if all_done {
                    WorkflowStatus::Completed
                } else if waiting {
                    WorkflowStatus::AwaitingHuman
                } else {
                    WorkflowStatus::Running
                };
                self.config.spend_stopped = false;
                self.tripped = false;
            }
            Command::Rewind { fresh } => {
                self.require_live()?;
                for f in fresh {
                    let at = self.index(&f.task)?;
                    let t = &mut self.entries[at].task;
                    t.status = f.status;
                    t.attempt += 1;
                    t.tokens += f.stopped_tokens;
                    t.held_attempts = 0;
                    t.timed_out_attempts = 0;
                    t.artifacts.clear();
                    t.code.clone_from(&f.code);
                    t.message.clone_from(&f.message);
                    t.role.clone_from(&f.role);
                    t.provider.clear();
                    t.provider_run.clear();
                    t.external_run.clear();
                    t.retry_not_before = None;
                    t.estimate = 0;
                    t.clock = None;
                    t.progress_at = None;
                    t.auto_millis = 0;
                    t.auto_hard_millis = 0;
                    t.awaits = false;
                    t.undecided_failure = false;
                    self.marks[at] = Mark::default();
                }
                // A rewound task can look as it did (Blocked, a new code of the same kind): settle reads it again.
                self.unsettled = true;
                self.status = WorkflowStatus::Running;
            }
            Command::Cancel => {
                let statuses: Vec<RunStatus> = self.entries.iter().map(|e| e.task.status).collect();
                if let Some(flags) = cancelled_flags(self.status, &statuses) {
                    for (e, flag) in self.entries.iter_mut().zip(flags) {
                        if flag {
                            e.task.status = RunStatus::Cancelled;
                            self.events.push(Event::TaskCancelled {
                                task: e.task.id.clone(),
                            });
                        }
                    }
                    self.events.push(Event::WorkflowCancelled);
                    self.status = WorkflowStatus::Cancelled;
                }
            }
        }
        Ok(())
    }

    /// `releaseRoleBudgetHolds`: a task parked for a spent role budget is Ready once its role has budget again.
    fn release_budget_holds(&mut self) {
        for at in 0..self.entries.len() {
            let e = &self.entries[at];
            if e.task.status != RunStatus::Blocked || e.task.code != ROLE_BUDGET_SPENT {
                continue;
            }
            // The role that would do the work now, so a task released here is not parked again by dispatch. A task parked
            // under no role is released, as before.
            let spent = !e.task.role.is_empty()
                && self.role_spent(if self.passes_to_takeover(e) {
                    self.budget_role(e)
                } else {
                    &e.task.role
                });
            if !spent {
                let t = &mut self.entries[at].task;
                t.status = RunStatus::Ready;
                t.code.clear();
                t.message.clear();
            }
        }
    }

    /// One session's report (`WorkflowEngine.reconcile`'s per-handle body).
    fn reconcile(&mut self, obs: &Observation) {
        let at = self.index(&obs.task).expect("checked by the caller");
        let task = self.entries[at].task.clone();
        if matches!(task.status, RunStatus::Completed | RunStatus::Cancelled) {
            return;
        }
        let previous = task.status;
        let mut next = task;
        if let Some(tokens) = obs.usage {
            next.tokens += tokens;
            self.events.push(Event::ProviderUsageRecorded {
                task: obs.task.clone(),
                report: UsageReport::Observed,
            });
        }
        if obs.verdict == Verdict::Rejected && previous != RunStatus::Failed {
            self.events.push(Event::VerificationFailed {
                task: obs.task.clone(),
                reason: obs.message.clone(),
            });
        }
        let mapped = if obs.verdict != Verdict::Pass {
            RunStatus::Failed
        } else {
            match obs.status {
                SessionStatus::Planning => RunStatus::Planning,
                SessionStatus::AwaitingApproval => RunStatus::AwaitingApproval,
                SessionStatus::Running => RunStatus::Running,
                SessionStatus::Completed => RunStatus::Completed,
                SessionStatus::Failed => RunStatus::Failed,
                SessionStatus::Unknown => previous,
            }
        };
        let safe = if mapped == previous || can_transition(previous, mapped) {
            mapped
        } else {
            previous
        };
        let merged = merge_keeping_passed(
            &next.artifacts,
            &obs.artifacts,
            previous == RunStatus::Completed,
            safe != RunStatus::Failed,
        );
        for artifact in &merged {
            if !next.artifacts.iter().any(|a| a.id == artifact.id) {
                self.events.push(Event::ArtifactCreated {
                    task: obs.task.clone(),
                    artifact: artifact.id.clone(),
                });
            }
        }
        if safe == RunStatus::Completed && previous != RunStatus::Completed {
            self.events.push(Event::TaskCompleted {
                task: obs.task.clone(),
            });
        }
        next.artifacts = merged;
        next.status = safe;
        match obs.verdict {
            Verdict::Pass => {}
            Verdict::GateTurnedBack => set_reason(&mut next, GATE_VERDICT_BLOCKED, &obs.message),
            Verdict::ContractViolated => {
                set_reason(&mut next, OUTPUT_CONTRACT_VIOLATION, &obs.message);
            }
            Verdict::Rejected => set_reason(&mut next, TASK_OUTPUT_REJECTED, &obs.message),
        }
        if safe == RunStatus::Failed && previous != RunStatus::Failed {
            self.marks[at].just_failed = true;
        }
        self.entries[at].task = next;
    }

    /// Whether `e` is work a takeover hands to the acting role: the host's, an agent's, and not begun
    /// (`TaskRun.canPassToTakeover`), or already the acting role's.
    fn passes_to_takeover(&self, e: &Entry) -> bool {
        self.takeover_of(e).is_some()
    }

    /// The takeover `e` falls under, if any.
    fn takeover_of(&self, e: &Entry) -> Option<&Takeover> {
        self.config.takeovers.iter().find(|k| {
            e.task.role == k.role
                || (e.spec.budget_role == k.host
                    && e.spec.executor == Executor::RoleAgent
                    && matches!(
                        e.task.status,
                        RunStatus::Created | RunStatus::Blocked | RunStatus::Ready
                    ))
        })
    }

    /// The role whose budget `e` counts against as things stand (`actingRole`), empty for none.
    fn budget_role<'a>(&'a self, e: &'a Entry) -> &'a str {
        match self.takeover_of(e) {
            Some(k) => &k.role,
            None => &e.spec.budget_role,
        }
    }

    /// `roleTokenBudget`: a role acting for others spends the one total its takeovers brought
    /// ([`antagonist::token_budget`]); any other role, its own budget.
    fn budget_of(&self, role: &str) -> Option<u64> {
        let brought: Vec<Brought> = self
            .config
            .takeovers
            .iter()
            .filter(|k| k.role == role)
            .map(|k| Brought {
                seat: k.seat,
                ceiling: k.ceiling,
                host_spent: self.role_tokens(&k.host),
                host_spent_at_grant: k.host_tokens_at_grant,
            })
            .collect();
        antagonist::token_budget(self.budgets.get(role).copied(), &brought)
    }

    /// `roleBudgetSpent`.
    fn role_spent(&self, role: &str) -> bool {
        !role.is_empty()
            && self
                .budget_of(role)
                .is_some_and(|b| self.role_tokens(role) >= b)
    }

    /// Tokens `role` has spent in the run.
    fn role_tokens(&self, role: &str) -> u64 {
        self.entries
            .iter()
            .filter(|e| e.task.role == role)
            .map(|e| e.task.tokens)
            .sum()
    }

    /// `stopRolesOverBudget`: a task under way whose role has spent its budget is parked as a fresh attempt.
    fn stop_over_budget(&mut self, effects: &mut Vec<Effect>) {
        for at in 0..self.entries.len() {
            let t = &self.entries[at].task;
            if !STOPPABLE.contains(&t.status) || t.role.is_empty() {
                continue;
            }
            let Some(budget) = self.budget_of(&t.role) else {
                continue;
            };
            if self.role_tokens(&t.role) < budget {
                continue;
            }
            let t = &mut self.entries[at].task;
            effects.push(Effect::CancelSession {
                task: t.id.clone(),
                attempt: t.attempt,
                why: StopCause::RoleBudget,
            });
            t.status = RunStatus::Blocked;
            t.attempt += 1;
            t.held_attempts += 1;
            set_reason(t, ROLE_BUDGET_SPENT, "");
        }
    }

    /// `stopStepsOverAllowance`: a step that has used its whole allowance fails without a retry.
    fn stop_over_allowance(&mut self, effects: &mut Vec<Effect>) {
        for at in 0..self.entries.len() {
            let Some(allowance) = self.entries[at].spec.allowance else {
                continue;
            };
            let t = &mut self.entries[at].task;
            if !STOPPABLE.contains(&t.status) || t.tokens < allowance {
                continue;
            }
            effects.push(Effect::CancelSession {
                task: t.id.clone(),
                attempt: t.attempt,
                why: StopCause::Allowance,
            });
            t.status = RunStatus::Failed;
            set_reason(t, STEP_ALLOWANCE_EXCEEDED, "");
            self.marks[at].just_failed = true;
        }
    }

    /// `refreshReadiness`'s dependency half, repeated until nothing moves (a skipped branch settles what waits on it).
    fn settle(&mut self, effects: &mut Vec<Effect>) {
        let mut due = std::mem::take(&mut self.unsettled);
        loop {
            for (read, entry) in self.graph.iter_mut().zip(&self.entries) {
                let now = Some(run_state(&entry.task));
                due |= read.run != now;
                read.run = now;
            }
            if !std::mem::take(&mut due) {
                return;
            }
            for (at, settlement) in readiness::settle(&self.graph) {
                let entry = &mut self.entries[at];
                let mark = &mut self.marks[at];
                match settlement {
                    Settlement::Waiting => {}
                    Settlement::Met { .. } if !entry.spec.release_check => {
                        entry.task.status = RunStatus::Ready;
                        entry.task.code.clear();
                        entry.task.message.clear();
                    }
                    Settlement::Met {
                        granted_approval_ancestor: granted,
                    } => {
                        // A task that waits on another answer is asked about once that is in: `answered` settles again.
                        if !mark.vetoed && mark.waiting.is_none() {
                            mark.waiting = Some(Waiting::Release);
                            effects.push(Effect::CheckRelease {
                                task: entry.task.id.clone(),
                                attempt: entry.task.attempt,
                                granted,
                            });
                        }
                    }
                    Settlement::Unreachable => {
                        entry.task.status = RunStatus::Cancelled;
                        set_reason(&mut entry.task, CONDITION_NOT_MET, "");
                    }
                }
            }
        }
    }

    /// What changed since the last step reported, as a step's output; what is reported becomes what the next step compares to.
    fn report(&mut self) -> StepOutput {
        let mut out = StepOutput::default();
        for (entry, was) in self.entries.iter().zip(&mut self.reported) {
            let now = &entry.task;
            let mut delta = Delta {
                task: String::new(),
                ..Delta::default()
            };
            let mut changed = false;
            if now.status != was.status {
                delta.status = Some(now.status);
                changed = true;
            }
            if now.code != was.code {
                delta.code = Some(now.code.clone());
                changed = true;
            }
            if now.message != was.message {
                delta.message = Some(now.message.clone());
                changed = true;
            }
            if now.attempt != was.attempt {
                delta.attempt = Some(now.attempt);
                changed = true;
            }
            if now.held_attempts != was.held_attempts {
                delta.held_attempts = Some(now.held_attempts);
                changed = true;
            }
            if now.timed_out_attempts != was.timed_out_attempts {
                delta.timed_out_attempts = Some(now.timed_out_attempts);
                changed = true;
            }
            if now.clock != was.clock {
                delta.clock = Some(now.clock);
                changed = true;
            }
            if now.external_run != was.external_run {
                delta.external_run = Some(now.external_run.clone());
                changed = true;
            }
            if now.provider != was.provider {
                delta.provider = Some(now.provider.clone());
                changed = true;
            }
            if now.provider_run != was.provider_run {
                delta.provider_run = Some(now.provider_run.clone());
                changed = true;
            }
            if now.tokens != was.tokens {
                delta.tokens = Some(now.tokens);
                changed = true;
            }
            if now.artifacts != was.artifacts {
                delta.artifact_ids = Some(now.artifacts.iter().map(|a| a.id.clone()).collect());
                changed = true;
            }
            if changed {
                delta.task = now.id.clone();
                *was = Reported::of(now);
                out.deltas.push(delta);
            }
        }
        if self.status != self.reported_status {
            out.run_status = Some(self.status);
            self.reported_status = self.status;
        }
        out.persist = !out.deltas.is_empty() || out.run_status.is_some();
        out
    }

    /// The snapshot of section 7: the run's status, then every task sorted by id, one canonical line each. Messages have
    /// their spaces written as `_` so a line splits on spaces.
    pub fn snapshot(&self) -> String {
        let mut tasks: Vec<&Entry> = self.entries.iter().collect();
        tasks.sort_by(|a, b| a.task.id.cmp(&b.task.id));
        let mut text = format!("run={}", workflow_name(self.status));
        for entry in tasks {
            let t = &entry.task;
            text.push_str(&format!(
                " {}:{}:{}:{}:{}:{}:{}:{}:{}:{}:{}:{}:{}:{}:{}:{}",
                t.id,
                status_name(t.status),
                t.attempt,
                dash(&t.code),
                dash(&t.message.replace(' ', "_")),
                u8::from(t.undecided_failure),
                t.tokens,
                t.held_attempts,
                t.timed_out_attempts,
                dash(&t.provider),
                dash(&t.provider_run),
                t.retry_not_before.map_or("-".to_owned(), |n| n.to_string()),
                t.estimate,
                dash(&t.external_run),
                clock_text(t.clock),
                dash(
                    &t.artifacts
                        .iter()
                        .map(|a| a.id.as_str())
                        .collect::<Vec<_>>()
                        .join("+")
                ),
            ));
        }
        text
    }
}

/// A gap longer than this between two looks means the app was closed or the machine slept.
const AWAY_AFTER_MILLIS: i64 = 2 * 60_000;
/// The heartbeat is rewritten at most this often.
const HEARTBEAT_MILLIS: i64 = 60_000;

#[derive(Debug, PartialEq, Eq)]
enum Verdict2 {
    Ok,
    Soft,
    Hard,
}

/// A new clock for an attempt.
fn begin(attempt: u32, now: i64, auto_millis: i64, auto_hard_millis: i64) -> Clock {
    Clock {
        attempt,
        started_at: now,
        auto_millis,
        auto_hard_millis,
        waited_millis: 0,
        waiting_since: None,
        last_seen: now,
        progress_at: now,
        soft_at: None,
        active_at_end: None,
    }
}

/// `ActiveClock.active`.
fn active(clock: &Clock, now: i64) -> i64 {
    let open = clock.waiting_since.map_or(0, |w| (now - w).max(0));
    (now - clock.started_at - clock.waited_millis - open).max(0)
}

/// Moves a clock to `now`: waits and time away do not count, and the heartbeat is written at most once a minute.
fn step_clock(clock: Clock, now: i64, counting: bool, progress_at: Option<i64>) -> Clock {
    let at = now.max(clock.last_seen);
    let mut next = clock;
    let gap = at - clock.last_seen;
    if gap > AWAY_AFTER_MILLIS && clock.waiting_since.is_none() {
        next.waited_millis += gap;
        next.last_seen = at;
    }
    if !counting && next.waiting_since.is_none() {
        next.waiting_since = Some(at);
        next.last_seen = at;
    } else if counting {
        if let Some(w) = next.waiting_since {
            next.waited_millis += (at - w).max(0);
            next.waiting_since = None;
            next.last_seen = at;
        }
    }
    if let Some(p) = progress_at {
        if p > next.progress_at && at - next.last_seen >= HEARTBEAT_MILLIS {
            next.progress_at = p.min(at);
            next.last_seen = at;
        }
    }
    if at - next.last_seen >= HEARTBEAT_MILLIS {
        next.last_seen = at;
    }
    next
}

/// `DeadlinePolicy.hardFor`.
fn hard_for(allowance: i64) -> i64 {
    if allowance <= 0 {
        0
    } else {
        (allowance * 2).max(allowance + 5 * 60_000)
    }
}

/// `DeadlinePolicy.effective`: the allowance and the hard stop, `(0, 0)` for none.
fn allowance(limit: TimeLimit, clock: &Clock) -> (i64, i64) {
    match limit {
        TimeLimit::Auto => (clock.auto_millis, clock.auto_hard_millis),
        TimeLimit::Off => (0, 0),
        TimeLimit::Minutes(m) => {
            let millis = i64::from(m) * 60_000;
            (millis, hard_for(millis))
        }
    }
}

/// What a clock means now: nothing, the soft point passed, or a hard stop (the ceiling, or past the allowance and silent).
fn verdict(
    clock: &Clock,
    allowed: i64,
    hard: i64,
    now: i64,
    counting: bool,
    progress_at: Option<i64>,
) -> Verdict2 {
    if allowed <= 0 || !counting {
        return Verdict2::Ok;
    }
    let active = active(clock, now);
    if active >= hard {
        return Verdict2::Hard;
    }
    if active < allowed {
        return Verdict2::Ok;
    }
    let window = (allowed / 10).clamp(2 * 60_000, 10 * 60_000);
    if let Some(p) = progress_at {
        if now - p.max(clock.progress_at) >= window {
            return Verdict2::Hard;
        }
    }
    if clock.soft_at.is_none() {
        Verdict2::Soft
    } else {
        Verdict2::Ok
    }
}

const STOPPABLE: [RunStatus; 3] = [
    RunStatus::Planning,
    RunStatus::Running,
    RunStatus::Verifying,
];

fn set_reason(task: &mut Task, code: &str, message: &str) {
    task.code = code.to_owned();
    task.message = message.to_owned();
}

/// `LinkedHashMap.put`: replaces in place, or appends.
fn put(list: &mut Vec<Artifact>, artifact: Artifact) {
    match list.iter().position(|a| a.id == artifact.id) {
        Some(at) => list[at] = artifact,
        None => list.push(artifact),
    }
}

/// `mergeArtifactsKeepingPassed` (`ArtifactRetention.kt`): an attempt that did not pass never overwrites the output of one
/// that did; its artifact is stored beside it as `<id>#not-passed`.
pub fn merge_keeping_passed(
    existing: &[Artifact],
    incoming: &[Artifact],
    had_passed: bool,
    attempt_passed: bool,
) -> Vec<Artifact> {
    if incoming.is_empty() {
        return existing.to_vec();
    }
    let mut merged = existing.to_vec();
    for artifact in incoming {
        let held = merged.iter().find(|a| a.id == artifact.id);
        let replaces_passed = had_passed
            && !attempt_passed
            && held.is_some_and(|h| !h.not_passed && h.key != artifact.key);
        if replaces_passed {
            put(
                &mut merged,
                Artifact {
                    id: format!("{}#not-passed", artifact.id),
                    key: artifact.key.clone(),
                    not_passed: true,
                },
            );
        } else {
            put(&mut merged, artifact.clone());
        }
    }
    merged
}

/// Kotlin's code on a system step while it is being started: found with no external run, it may or may not have run.
pub const DISPATCH_IN_FLIGHT: &str = "DISPATCH_IN_FLIGHT";

/// Blocking code: the task's executor integration is not available in this runtime.
pub const EXECUTOR_UNAVAILABLE: &str = "EXECUTOR_INTEGRATION_UNAVAILABLE";
/// Blocking code: a branch not taken.
pub const CONDITION_NOT_MET: &str = "CONDITION_NOT_MET";
/// Blocking code: an optional step set aside for good.
pub const OPTIONAL_STEP_SKIPPED: &str = "OPTIONAL_STEP_SKIPPED";

/// Blocking code: the task's role has spent its token budget.
pub const ROLE_BUDGET_SPENT: &str = "ROLE_BUDGET_SPENT";
/// Blocking code: an effect may or may not have happened.
pub const OUTCOME_UNCERTAIN: &str = "OUTCOME_UNCERTAIN";

/// Blocking code: the step has used its whole token allowance.
pub const STEP_ALLOWANCE_EXCEEDED: &str = "STEP_ALLOWANCE_EXCEEDED";
/// Kotlin's code for a step sent to another device whose outcome the relay lost.
pub const RELAY_LEASE_LOST: &str = "RELAY_LEASE_LOST";
/// Blocking code: a spend cap stopped the run.
pub const SPEND_CAP_STOP: &str = "SPEND_CAP_STOP";
/// Blocking code: a change nobody approved.
pub const APPROVAL_NOT_GRANTED: &str = "APPROVAL_NOT_GRANTED";
/// Blocking code: a gate turned the output back.
pub const GATE_VERDICT_BLOCKED: &str = "gate-verdict-blocked";
/// Blocking code: the output does not keep its contract.
pub const OUTPUT_CONTRACT_VIOLATION: &str = "OUTPUT_CONTRACT_VIOLATION";
/// Blocking code: an output check rejected the output.
pub const TASK_OUTPUT_REJECTED: &str = "TASK_OUTPUT_REJECTED";

/// A task as settling reads it.
fn run_state(task: &Task) -> RunState {
    RunState {
        status: task.status,
        why: why(&task.code),
        undecided_failure: task.undecided_failure,
    }
}

/// The reduction of a blocking code the settling reads.
fn why(code: &str) -> Why {
    match code {
        EXECUTOR_UNAVAILABLE | ROLE_BUDGET_SPENT | SPEND_CAP_STOP => Why::Held,
        CONDITION_NOT_MET => Why::ConditionNotMet,
        APPROVAL_NOT_GRANTED => Why::ApprovalNotGranted,
        OPTIONAL_STEP_SKIPPED => Why::OptionalSkipped,
        _ => Why::Other,
    }
}

/// A clock as the snapshot writes it: its numbers joined by `/`, `-` for none.
pub fn clock_text(clock: Option<Clock>) -> String {
    let opt = |v: Option<i64>| v.map_or("-".to_owned(), |n| n.to_string());
    clock.map_or("-".to_owned(), |c| {
        format!(
            "{}/{}/{}/{}/{}/{}/{}/{}/{}/{}",
            c.attempt,
            c.started_at,
            c.auto_millis,
            c.auto_hard_millis,
            c.waited_millis,
            opt(c.waiting_since),
            c.last_seen,
            c.progress_at,
            opt(c.soft_at),
            opt(c.active_at_end)
        )
    })
}

fn dash(text: &str) -> &str {
    if text.is_empty() {
        "-"
    } else {
        text
    }
}

/// `TaskRunStatus` as Kotlin names it.
pub fn status_name(status: RunStatus) -> &'static str {
    match status {
        RunStatus::Created => "Created",
        RunStatus::Blocked => "Blocked",
        RunStatus::Ready => "Ready",
        RunStatus::Planning => "Planning",
        RunStatus::AwaitingApproval => "AwaitingApproval",
        RunStatus::Running => "Running",
        RunStatus::Verifying => "Verifying",
        RunStatus::Retrying => "Retrying",
        RunStatus::Completed => "Completed",
        RunStatus::Failed => "Failed",
        RunStatus::Escalated => "Escalated",
        RunStatus::Cancelled => "Cancelled",
    }
}

/// `WorkflowRunStatus` as Kotlin names it.
pub fn workflow_name(status: WorkflowStatus) -> &'static str {
    match status {
        WorkflowStatus::Created => "Created",
        WorkflowStatus::Running => "Running",
        WorkflowStatus::AwaitingHuman => "AwaitingHuman",
        WorkflowStatus::Completed => "Completed",
        WorkflowStatus::Failed => "Failed",
        WorkflowStatus::Cancelled => "Cancelled",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn entry(id: &str, status: RunStatus) -> Entry {
        Entry {
            task: Task {
                id: id.into(),
                status,
                attempt: 1,
                code: String::new(),
                message: String::new(),
                undecided_failure: false,
                role: String::new(),
                tokens: 0,
                held_attempts: 0,
                artifacts: Vec::new(),
                timed_out_attempts: 0,
                provider: String::new(),
                provider_run: String::new(),
                retry_not_before: None,
                estimate: 0,
                external_run: String::new(),
                unavailable: false,
                clock: None,
                progress_at: None,
                auto_millis: 0,
                auto_hard_millis: 0,
                awaits: false,
            },
            spec: Spec {
                id: id.into(),
                depends_on: Vec::new(),
                condition: Condition::Always,
                human_approval: false,
                release_check: false,
                executor: Executor::Other,
                effectful: false,
                time_limit: TimeLimit::Off,
                budget_role: String::new(),
                allowance: None,
            },
        }
    }

    const MIN: i64 = 60_000;

    /// A clock for attempt 1 begun at `now` with eight minutes of allowance and sixteen to the hard stop.
    fn auto8(now: i64) -> Clock {
        begin(1, now, 8 * MIN, 16 * MIN)
    }

    fn judge(clock: &Clock, now: i64, limit: TimeLimit, progress: Option<i64>) -> Verdict2 {
        let (allowed, hard) = allowance(limit, clock);
        verdict(clock, allowed, hard, now, true, progress)
    }

    #[test]
    fn a_wait_opens_and_closes_and_does_not_count() {
        let c = step_clock(auto8(0), MIN, true, None);
        let c = step_clock(c, 2 * MIN, false, None);
        assert_eq!(c.waiting_since, Some(2 * MIN));
        assert_eq!(active(&c, 100 * MIN), 2 * MIN);
        let c = step_clock(c, 30 * MIN, true, None);
        assert_eq!(c.waiting_since, None);
        assert_eq!(c.waited_millis, 28 * MIN);
        assert_eq!(active(&c, 30 * MIN), 2 * MIN);
    }

    #[test]
    fn a_gap_over_two_minutes_is_away_not_active() {
        let c = step_clock(auto8(0), MIN, true, None);
        let c = step_clock(c, 61 * MIN, true, None);
        assert_eq!(active(&c, 61 * MIN), MIN);
    }

    #[test]
    fn a_clock_stepped_backwards_never_goes_negative_or_moves() {
        let c = auto8(10 * MIN);
        assert_eq!(active(&c, 5 * MIN), 0);
        assert_eq!(step_clock(c, 5 * MIN, true, None), c);
    }

    #[test]
    fn the_heartbeat_is_written_at_most_once_a_minute() {
        let c = auto8(0);
        assert_eq!(step_clock(c, 30_000, true, None), c);
        let beat = step_clock(c, MIN, true, None);
        assert_eq!(beat.last_seen, MIN);
        assert_eq!(step_clock(beat, MIN + 30_000, true, None), beat);
    }

    #[test]
    fn the_soft_point_is_marked_once_at_the_allowance() {
        let mut c = auto8(0);
        assert_eq!(judge(&c, 7 * MIN, TimeLimit::Auto, None), Verdict2::Ok);
        assert_eq!(judge(&c, 8 * MIN, TimeLimit::Auto, None), Verdict2::Soft);
        c.soft_at = Some(8 * MIN);
        assert_eq!(judge(&c, 9 * MIN, TimeLimit::Auto, None), Verdict2::Ok);
    }

    #[test]
    fn no_limit_never_stops_and_the_keepers_minutes_win() {
        assert_eq!(
            judge(&auto8(0), 500 * MIN, TimeLimit::Off, None),
            Verdict2::Ok
        );
        let none = begin(1, 0, 0, 0);
        assert_eq!(judge(&none, 500 * MIN, TimeLimit::Auto, None), Verdict2::Ok);
        assert_eq!(
            judge(&auto8(0), 20 * MIN, TimeLimit::Minutes(60), None),
            Verdict2::Ok
        );
    }

    #[test]
    fn past_the_allowance_silence_stops_and_a_sign_of_life_runs_to_the_ceiling() {
        assert_eq!(
            judge(&auto8(0), 16 * MIN, TimeLimit::Auto, None),
            Verdict2::Hard
        );
        assert_eq!(
            judge(&auto8(0), 11 * MIN, TimeLimit::Auto, Some(0)),
            Verdict2::Hard
        );
        // Silence alone, before the allowance, never stops.
        assert_eq!(
            judge(&auto8(0), 7 * MIN, TimeLimit::Auto, Some(0)),
            Verdict2::Ok
        );
        // A Source that shows no sign of life is judged by the ceiling alone.
        assert_eq!(
            judge(&auto8(0), 12 * MIN, TimeLimit::Auto, None),
            Verdict2::Soft
        );
        let mut alive = auto8(0);
        alive.soft_at = Some(8 * MIN);
        assert_eq!(
            judge(&alive, 12 * MIN, TimeLimit::Auto, Some(11 * MIN)),
            Verdict2::Ok
        );
        assert_eq!(
            judge(&alive, 16 * MIN, TimeLimit::Auto, Some(15 * MIN)),
            Verdict2::Hard
        );
    }

    /// One running task under the queen's allowance, last looked at at `seen`.
    fn clocked(seen: i64) -> RunMachine {
        let mut running = entry("a", RunStatus::Running);
        running.spec.time_limit = TimeLimit::Auto;
        running.task.auto_millis = 8 * MIN;
        running.task.auto_hard_millis = 16 * MIN;
        let mut clock = auto8(0);
        clock.last_seen = seen;
        running.task.clock = Some(clock);
        RunMachine::open(WorkflowStatus::Running, vec![running])
    }

    fn deadlines(machine: &mut RunMachine, inputs: &[Input]) -> StepOutput {
        machine
            .step_passes(inputs, passes::DEADLINES)
            .expect("step")
    }

    #[test]
    fn the_ceiling_fails_the_task_and_asks_for_its_session_to_stop() {
        let mut machine = clocked(15 * MIN);
        let out = deadlines(&mut machine, &[Input::Tick { now: 16 * MIN }]);
        let task = &machine.entries()[0].task;
        assert_eq!(task.status, RunStatus::Failed);
        assert_eq!(task.timed_out_attempts, 1);
        assert_eq!(task.clock.and_then(|c| c.active_at_end), Some(16 * MIN));
        assert!(matches!(
            out.effects.as_slice(),
            [Effect::CancelSession {
                why: StopCause::Deadline,
                ..
            }]
        ));
    }

    #[test]
    fn the_soft_point_leaves_the_task_running_and_is_noted_once() {
        let mut machine = clocked(8 * MIN);
        let out = deadlines(&mut machine, &[Input::Tick { now: 9 * MIN }]);
        assert!(matches!(
            out.effects.as_slice(),
            [Effect::NoteSoftDeadline { .. }]
        ));
        assert_eq!(machine.entries()[0].task.status, RunStatus::Running);
        let out = deadlines(&mut machine, &[Input::Tick { now: 9 * MIN + 1 }]);
        assert!(out.effects.is_empty(), "noted again: {:?}", out.effects);
    }

    #[test]
    fn a_paused_or_spend_stopped_run_never_advances_its_clocks() {
        for (paused, spend_stopped) in [(true, false), (false, true)] {
            let mut machine = clocked(0);
            let flags = Input::Flags {
                paused,
                spend_stopped,
            };
            let out = deadlines(&mut machine, &[flags, Input::Tick { now: 500 * MIN }]);
            assert!(out.effects.is_empty(), "stopped: {:?}", out.effects);
            assert_eq!(machine.entries()[0].task.status, RunStatus::Running);
        }
    }

    #[test]
    fn a_task_with_no_clock_starts_a_full_allowance_now() {
        let mut machine = clocked(0);
        machine.entries[0].task.clock = None;
        let out = deadlines(&mut machine, &[Input::Tick { now: 500 * MIN }]);
        assert!(out.effects.is_empty(), "stopped: {:?}", out.effects);
        let clock = machine.entries()[0].task.clock;
        assert_eq!(clock.map(|c| c.started_at), Some(500 * MIN));
    }

    #[test]
    fn a_snapshot_lists_tasks_sorted_by_id_whatever_the_run_order() {
        let machine = RunMachine::open(
            WorkflowStatus::Running,
            vec![entry("b", RunStatus::Ready), entry("a", RunStatus::Blocked)],
        );
        assert_eq!(
            machine.snapshot(),
            "run=Running a:Blocked:1:-:-:0:0:0:0:-:-:-:0:-:-:- b:Ready:1:-:-:0:0:0:0:-:-:-:0:-:-:-"
        );
    }

    #[test]
    fn a_held_veto_is_asked_about_once_a_cycle() {
        let mut held = entry("a", RunStatus::Blocked);
        held.spec.release_check = true;
        let mut machine = RunMachine::open(WorkflowStatus::Running, vec![held]);
        let settle = |m: &mut RunMachine, inputs: &[Input]| {
            m.step_passes(inputs, passes::SETTLE).expect("step")
        };
        let out = settle(&mut machine, &[Input::Tick { now: 1 }]);
        assert_eq!(out.effects.len(), 1);
        let out = settle(
            &mut machine,
            &[Input::Veto {
                task: "a".into(),
                code: "HELD".into(),
                message: "why".into(),
                cancel: false,
            }],
        );
        assert!(out.effects.is_empty(), "asked again: {:?}", out.effects);
        assert_eq!(machine.entries()[0].task.status, RunStatus::Blocked);
        assert_eq!(machine.entries()[0].task.code, "HELD");
        assert!(settle(&mut machine, &[]).effects.is_empty());
        // The next cycle asks once more: what was missing may be there now.
        let out = settle(&mut machine, &[Input::Tick { now: 2 }]);
        assert_eq!(out.effects.len(), 1);
        let out = settle(
            &mut machine,
            &[Input::Veto {
                task: "a".into(),
                code: "HELD".into(),
                message: "why".into(),
                cancel: false,
            }],
        );
        assert!(out.effects.is_empty());
        let out = settle(
            &mut machine,
            &[Input::Keeper(Command::Rewind {
                fresh: vec![Fresh {
                    task: "a".into(),
                    status: RunStatus::Blocked,
                    code: String::new(),
                    message: String::new(),
                    role: String::new(),
                    stopped_tokens: 0,
                }],
            })],
        );
        assert_eq!(out.effects.len(), 1);
        assert!(matches!(
            out.effects[0],
            Effect::CheckRelease { granted: false, .. }
        ));
    }

    fn ready_agent(id: &str, role: &str) -> Entry {
        let mut e = entry(id, RunStatus::Ready);
        e.spec.executor = Executor::RoleAgent;
        e.spec.budget_role = role.into();
        e
    }

    fn prepared(task: &str, provider: &str, estimate: u64, plan_gate: bool) -> Input {
        Input::Prepared {
            task: task.into(),
            provider: provider.into(),
            estimate,
            plan_gate,
        }
    }

    fn asked(out: &StepOutput) -> Vec<&str> {
        out.effects
            .iter()
            .filter_map(|e| match e {
                Effect::Prepare { task, .. } => Some(task.as_str()),
                _ => None,
            })
            .collect()
    }

    #[test]
    fn a_task_refused_by_its_providers_limit_does_not_keep_the_slot_from_the_next() {
        let config = Config {
            max_concurrent: 2,
            provider_limits: BTreeMap::from([("one".to_owned(), 1)]),
            ..Config::default()
        };
        let mut machine = RunMachine::open_with(
            WorkflowStatus::Running,
            vec![
                ready_agent("a", ""),
                ready_agent("b", ""),
                ready_agent("c", ""),
            ],
            config,
        );
        let out = machine.step(&[Input::Tick { now: 1 }]).expect("step");
        assert_eq!(asked(&out), ["a", "b"]);
        let out = machine
            .step(&[
                prepared("a", "one", 1, false),
                prepared("b", "one", 1, false),
            ])
            .expect("step");
        assert_eq!(asked(&out), ["c"]);
        // The next cycle asks about it again.
        let out = machine
            .step(&[prepared("c", "one", 1, false)])
            .expect("step");
        assert!(asked(&out).is_empty());
        let out = machine.step(&[Input::Tick { now: 2 }]).expect("step");
        assert_eq!(asked(&out), ["b"]);
    }

    #[test]
    fn a_task_refused_by_its_roles_reservation_does_not_keep_the_slot_from_the_next() {
        let config = Config {
            max_concurrent: 2,
            ..Config::default()
        };
        let mut machine = RunMachine::open_with(
            WorkflowStatus::Running,
            vec![
                ready_agent("a", "r"),
                ready_agent("b", "r"),
                ready_agent("c", "other"),
            ],
            config,
        );
        machine.set_role_budget("r".into(), 100);
        let out = machine.step(&[Input::Tick { now: 1 }]).expect("step");
        assert_eq!(asked(&out), ["a", "b"]);
        let out = machine
            .step(&[prepared("a", "p", 80, false), prepared("b", "p", 80, false)])
            .expect("step");
        assert_eq!(asked(&out), ["c"]);
    }

    #[test]
    fn a_draft_with_no_plan_and_no_room_is_not_asked_about_again_in_the_cycle() {
        let config = Config {
            provider_limits: BTreeMap::from([("one".to_owned(), 1)]),
            ..Config::default()
        };
        let mut machine = RunMachine::open_with(
            WorkflowStatus::Running,
            vec![ready_agent("a", ""), ready_agent("b", "")],
            config,
        );
        machine.step(&[Input::Tick { now: 1 }]).expect("step");
        machine
            .step(&[prepared("a", "one", 1, true)])
            .expect("draft");
        // b is told to wait while a drafts; a's provider then plans in its run and starts.
        let out = machine
            .step(&[prepared("b", "one", 1, false)])
            .expect("step");
        assert!(asked(&out).is_empty());
        machine.entries[0].spec.executor = Executor::Other;
        let out = machine
            .step(&[Input::Drafted {
                task: "a".into(),
                tokens: None,
                plan: false,
            }])
            .expect("start");
        assert!(matches!(out.effects[0], Effect::StartSession { .. }));
        let mut machine = RunMachine::open_with(
            WorkflowStatus::Running,
            vec![ready_agent("a", ""), entry("busy", RunStatus::Running)],
            Config {
                max_concurrent: 2,
                provider_limits: BTreeMap::from([("one".to_owned(), 1)]),
                ..Config::default()
            },
        );
        machine.step(&[Input::Tick { now: 1 }]).expect("step");
        machine
            .step(&[prepared("a", "one", 1, true)])
            .expect("draft");
        machine.entries[1].task.provider = "one".into();
        let out = machine
            .step(&[Input::Drafted {
                task: "a".into(),
                tokens: None,
                plan: false,
            }])
            .expect("no room");
        assert!(out.effects.is_empty(), "drafted again: {:?}", out.effects);
    }

    /// Everything a step answers and the machine holds, for comparing two machines.
    fn run_through(machine: &mut RunMachine) -> (StepOutput, String) {
        let out = machine.step(&[Input::Tick { now: 9 }]).unwrap();
        (out, machine.snapshot())
    }

    #[test]
    fn a_reopened_machine_is_the_one_a_fresh_open_would_give() {
        let mut waits = entry("b", RunStatus::Blocked);
        waits.spec.depends_on = vec!["a".into()];
        waits.spec.release_check = true;
        let config = Config {
            max_concurrent: 1,
            ..Config::default()
        };
        let mut held = RunMachine::open_with(
            WorkflowStatus::Running,
            vec![
                entry("a", RunStatus::Completed),
                waits.clone(),
                ready_agent("c", "builder"),
            ],
            Config {
                paused: true,
                ..config.clone()
            },
        );
        held.set_role_budget("builder".into(), 0);
        // It has asked about a release, been vetoed, counted usage and named a clock: none of that may outlive the pass.
        held.step(&[Input::Tick { now: 5 }]).unwrap();
        held.step(&[
            Input::Veto {
                task: "b".into(),
                code: "X".into(),
                message: "no".into(),
                cancel: false,
            },
            Input::Observed {
                task: "c".into(),
                status: RunStatus::Running,
            },
        ])
        .ok();

        // Meanwhile the caller moved "a" back, and nothing else.
        let mut moved = entry("a", RunStatus::Failed);
        moved.task.attempt = 2;
        held.reopen(Reopen {
            status: WorkflowStatus::AwaitingHuman,
            changed: vec![moved.clone()],
            config: config.clone(),
            budgets: BTreeMap::from([("builder".into(), 50)]),
        })
        .unwrap();
        let mut fresh = RunMachine::open_with(
            WorkflowStatus::AwaitingHuman,
            vec![moved, waits, ready_agent("c", "builder")],
            config,
        );
        fresh.set_role_budget("builder".into(), 50);
        assert_eq!(run_through(&mut held), run_through(&mut fresh));
    }

    #[test]
    fn a_release_that_was_asked_is_asked_again_after_a_reopen_with_nothing_changed() {
        let mut waits = entry("b", RunStatus::Blocked);
        waits.spec.depends_on = vec!["a".into()];
        waits.spec.release_check = true;
        let mut machine = RunMachine::open(
            WorkflowStatus::Running,
            vec![entry("a", RunStatus::Completed), waits],
        );
        let first = machine.step(&[Input::Tick { now: 1 }]).unwrap();
        machine
            .reopen(Reopen {
                status: WorkflowStatus::Running,
                changed: Vec::new(),
                config: Config::default(),
                budgets: BTreeMap::new(),
            })
            .unwrap();
        let second = machine.step(&[Input::Tick { now: 1 }]).unwrap();
        assert_eq!(first.effects.len(), 1);
        assert_eq!(first, second);
    }

    #[test]
    fn a_reopen_that_names_an_unknown_task_changes_nothing() {
        let mut machine =
            RunMachine::open(WorkflowStatus::Running, vec![entry("a", RunStatus::Ready)]);
        let before = machine.snapshot();
        let refused = machine.reopen(Reopen {
            status: WorkflowStatus::Failed,
            changed: vec![entry("a", RunStatus::Failed), entry("z", RunStatus::Ready)],
            config: Config::default(),
            budgets: BTreeMap::new(),
        });
        assert_eq!(refused, Err(RunError::UnknownTask("z".into())));
        assert_eq!(machine.snapshot(), before);
    }

    #[test]
    fn the_availability_pass_parks_and_releases_without_asking_an_integration() {
        let system = |id: &str, status, gone| {
            let mut e = entry(id, status);
            e.spec.executor = Executor::System;
            e.task.unavailable = gone;
            e
        };
        let mut back = system("back", RunStatus::Blocked, false);
        back.task.code = EXECUTOR_UNAVAILABLE.into();
        let mut back_running = back.clone();
        back_running.task.id = "going".into();
        back_running.spec.id = "going".into();
        back_running.task.external_run = "r1".into();
        let mut uncertain = system("uncertain", RunStatus::Running, true);
        uncertain.spec.effectful = true;
        let mut starting = system("starting", RunStatus::Running, true);
        starting.task.code = DISPATCH_IN_FLIGHT.into();
        let mut machine = RunMachine::open(
            WorkflowStatus::Running,
            vec![
                back,
                back_running,
                system("gone", RunStatus::Ready, true),
                uncertain,
                starting,
            ],
        );
        let out = machine
            .step_passes(&[Input::Tick { now: 1 }], passes::AVAILABILITY)
            .unwrap();
        let now: Vec<_> = machine
            .entries()
            .iter()
            .map(|e| (e.task.status, e.task.code.as_str()))
            .collect();
        assert_eq!(
            now,
            [
                (RunStatus::Ready, ""),
                (RunStatus::Running, ""),
                (RunStatus::Blocked, EXECUTOR_UNAVAILABLE),
                (RunStatus::Escalated, OUTCOME_UNCERTAIN),
                (RunStatus::Escalated, OUTCOME_UNCERTAIN),
            ]
        );
        assert_eq!(
            out.effects,
            ["uncertain", "starting"].map(|task| Effect::EnsureGate {
                task: task.into(),
                attempt: 1
            })
        );
    }

    #[test]
    fn an_idle_step_changes_nothing_and_asks_nothing() {
        // A working creature gets its clock on the first step, so the idle run waits on the keeper.
        let mut machine = RunMachine::open(
            WorkflowStatus::AwaitingHuman,
            vec![entry("a", RunStatus::AwaitingApproval)],
        );
        let before = machine.snapshot();
        let out = machine.step(&[Input::Tick { now: 5_000 }]).unwrap();
        assert_eq!(out, StepOutput::default());
        assert_eq!(machine.snapshot(), before);
        assert_eq!(machine.now(), 5_000);
    }

    #[test]
    fn a_failed_attempt_keeps_the_output_that_passed_beside_its_own() {
        let art = |id: &str, key: &str, np: bool| Artifact {
            id: id.into(),
            key: key.into(),
            not_passed: np,
        };
        let held = [art("a", "one", false)];
        let merged = merge_keeping_passed(&held, &[art("a", "two", false)], true, false);
        assert_eq!(
            merged,
            vec![art("a", "one", false), art("a#not-passed", "two", true)]
        );
        // The same content, or an attempt that passed, replaces in place.
        assert_eq!(
            merge_keeping_passed(&held, &[art("a", "one", false)], true, false),
            held.to_vec()
        );
        assert_eq!(
            merge_keeping_passed(&held, &[art("a", "two", false)], true, true),
            vec![art("a", "two", false)]
        );
    }

    #[test]
    fn a_provider_that_plans_inside_its_own_run_starts_in_planning() {
        let mut e = entry("a", RunStatus::Ready);
        e.spec.executor = Executor::RoleAgent;
        let mut m = RunMachine::open(WorkflowStatus::Running, vec![e]);
        let out = m.step(&[Input::Tick { now: 1 }]).unwrap();
        assert_eq!(asked(&out), ["a"]);
        let prepared = Input::Prepared {
            task: "a".into(),
            provider: "p".into(),
            estimate: 10,
            plan_gate: true,
        };
        assert!(matches!(
            m.step(&[prepared]).unwrap().effects[0],
            Effect::DraftPlan { .. }
        ));
        let drafted = Input::Drafted {
            task: "a".into(),
            tokens: None,
            plan: false,
        };
        assert!(matches!(
            m.step(&[drafted]).unwrap().effects[0],
            Effect::StartSession { planning: true, .. }
        ));
        let started = Input::Started {
            task: "a".into(),
            provider: "p".into(),
            provider_run: "r".into(),
        };
        let out = m.step(&[started]).unwrap();
        assert_eq!(out.deltas[0].status, Some(RunStatus::Planning));
        assert_eq!(out.events.len(), 3);
    }
    fn agent(id: &str, status: RunStatus, role: &str) -> Entry {
        let mut e = entry(id, status);
        e.spec.executor = Executor::RoleAgent;
        e.spec.budget_role = role.into();
        e
    }

    #[test]
    fn the_asks_and_the_start_carry_what_kotlin_needs_to_write_the_journal() {
        let mut m = RunMachine::open(
            WorkflowStatus::Running,
            vec![agent("a", RunStatus::Ready, "coder")],
        );
        m.step(&[Input::Tick { now: 1 }]).unwrap();
        let prepared = |plan_gate| Input::Prepared {
            task: "a".into(),
            provider: "p".into(),
            estimate: 10,
            plan_gate,
        };
        let out = m.step(&[prepared(true)]).unwrap();
        assert_eq!(
            out.effects,
            [Effect::DraftPlan {
                task: "a".into(),
                attempt: 1,
                provider: "p".into(),
            }]
        );
        let drafted = Input::Drafted {
            task: "a".into(),
            tokens: None,
            plan: false,
        };
        let out = m.step(&[drafted]).unwrap();
        assert_eq!(
            out.effects,
            [Effect::StartSession {
                task: "a".into(),
                attempt: 1,
                provider: "p".into(),
                planning: true,
            }]
        );
        let started = Input::Started {
            task: "a".into(),
            provider: "p".into(),
            provider_run: "r".into(),
        };
        let out = m.step(&[started]).unwrap();
        assert_eq!(
            out.events,
            [
                Event::AgentAssigned {
                    task: "a".into(),
                    role: "coder".into(),
                },
                Event::ExecutorAssigned { task: "a".into() },
                Event::TaskStarted {
                    task: "a".into(),
                    attempt: 1,
                },
            ]
        );
    }

    #[test]
    fn a_plan_that_waits_and_a_human_step_say_which_decision_is_required() {
        let mut human = entry("h", RunStatus::Ready);
        human.spec.executor = Executor::HumanApproval;
        let mut m = RunMachine::open(
            WorkflowStatus::Running,
            vec![human, agent("a", RunStatus::Ready, "")],
        );
        let out = m.step(&[Input::Tick { now: 1 }]).unwrap();
        assert_eq!(
            out.events,
            [Event::HumanDecisionRequired {
                task: "h".into(),
                decision: Decision::HumanApproval,
            }]
        );
        m.step(&[Input::Prepared {
            task: "a".into(),
            provider: "p".into(),
            estimate: 1,
            plan_gate: true,
        }])
        .unwrap();
        let out = m
            .step(&[Input::Drafted {
                task: "a".into(),
                tokens: Some(5),
                plan: true,
            }])
            .unwrap();
        assert_eq!(
            out.events,
            [Event::HumanDecisionRequired {
                task: "a".into(),
                decision: Decision::PlanGate,
            }]
        );
    }

    #[test]
    fn an_escalation_carries_the_reason_kotlin_sent() {
        let mut m = RunMachine::open(
            WorkflowStatus::Running,
            vec![entry("a", RunStatus::Running)],
        );
        let out = m
            .step(&[Input::Keeper(Command::EscalateTimedOut {
                task: "a".into(),
                reason: "took too long".into(),
            })])
            .unwrap();
        let why = Escalation::Given("took too long".into());
        assert_eq!(
            out.events,
            [
                Event::HumanDecisionRequired {
                    task: "a".into(),
                    decision: Decision::Escalated(why.clone()),
                },
                Event::TaskEscalated {
                    task: "a".into(),
                    why,
                },
            ]
        );
        let mut m = RunMachine::open(
            WorkflowStatus::AwaitingHuman,
            vec![entry("a", RunStatus::Escalated)],
        );
        let out = m
            .step(&[Input::Keeper(Command::ResolveEscalation {
                task: "a".into(),
                approved: false,
            })])
            .unwrap();
        assert_eq!(
            out.events,
            [
                Event::TaskFailed { task: "a".into() },
                Event::WorkflowFailed,
            ]
        );
    }

    #[test]
    fn a_report_names_the_new_artifact_and_the_rejection() {
        let mut m = RunMachine::open(
            WorkflowStatus::Running,
            vec![entry("a", RunStatus::Running)],
        );
        let out = m
            .step(&[Input::Reconcile(Observation {
                task: "a".into(),
                status: SessionStatus::Completed,
                verdict: Verdict::Pass,
                message: String::new(),
                usage: Some(7),
                artifacts: vec![Artifact {
                    id: "art-1".into(),
                    key: "k".into(),
                    not_passed: false,
                }],
            })])
            .unwrap();
        assert_eq!(
            out.events[..2],
            [
                Event::ProviderUsageRecorded {
                    task: "a".into(),
                    report: UsageReport::Observed,
                },
                Event::ArtifactCreated {
                    task: "a".into(),
                    artifact: "art-1".into(),
                },
            ]
        );
        let mut m = RunMachine::open(
            WorkflowStatus::Running,
            vec![entry("a", RunStatus::Running)],
        );
        let out = m
            .step(&[Input::Reconcile(Observation {
                task: "a".into(),
                status: SessionStatus::Completed,
                verdict: Verdict::Rejected,
                message: "no good".into(),
                usage: None,
                artifacts: Vec::new(),
            })])
            .unwrap();
        assert_eq!(
            out.events[0],
            Event::VerificationFailed {
                task: "a".into(),
                reason: "no good".into(),
            }
        );
    }

    #[test]
    fn a_stopped_session_journals_its_usage_or_the_refused_cancel() {
        let mut e = entry("a", RunStatus::Running);
        e.task.provider_run = "run-9".into();
        let mut m = RunMachine::open(WorkflowStatus::Running, vec![e]);
        let out = m
            .step(&[Input::Stopped {
                task: "a".into(),
                tokens: Some(3),
                refusal: None,
            }])
            .unwrap();
        assert_eq!(
            out.events,
            [Event::ProviderUsageRecorded {
                task: "a".into(),
                report: UsageReport::Stopped,
            }]
        );
        let out = m
            .step(&[Input::Stopped {
                task: "a".into(),
                tokens: Some(3),
                refusal: Some("provider said no".into()),
            }])
            .unwrap();
        assert_eq!(
            out.events,
            [Event::ExternalRunCancelFailed {
                task: "a".into(),
                run_id: "run-9".into(),
                reason: "provider said no".into(),
            }]
        );
    }

    #[test]
    fn a_stop_says_why_it_was_asked() {
        let mut e = agent("a", RunStatus::Running, "coder");
        e.task.role = "coder".into();
        e.task.tokens = 100;
        let mut m = RunMachine::open(WorkflowStatus::Running, vec![e]);
        let out = m
            .step(&[Input::RoleBudget {
                role: "coder".into(),
                budget: Some(50),
            }])
            .unwrap();
        assert_eq!(
            out.effects,
            [Effect::CancelSession {
                task: "a".into(),
                attempt: 1,
                why: StopCause::RoleBudget,
            }]
        );
    }

    #[test]
    fn a_prepare_that_cannot_be_answered_fails_the_task_before_it_starts_and_gives_the_slot_back() {
        let mut m = RunMachine::open(
            WorkflowStatus::Running,
            vec![
                agent("a", RunStatus::Ready, "r"),
                agent("b", RunStatus::Ready, "r"),
            ],
        );
        m.config.max_concurrent = 1;
        let out = m.step(&[Input::Tick { now: 1 }]).unwrap();
        assert_eq!(asked(&out), ["a"]);
        let out = m
            .step(&[Input::PrepareFailed { task: "a".into() }])
            .unwrap();
        assert_eq!(out.deltas[0].status, Some(RunStatus::Failed));
        // The failed task is undecided for what waits on it, and its slot is free for the next ready task.
        assert_eq!(asked(&out), ["b"]);
        assert!(m
            .step(&[Input::PrepareFailed { task: "a".into() }])
            .is_err());
    }

    #[test]
    fn a_step_runs_only_the_passes_it_is_given() {
        let open = || {
            let mut m = RunMachine::open(
                WorkflowStatus::Running,
                vec![agent("a", RunStatus::Ready, "")],
            );
            m.config.max_concurrent = 4;
            m
        };
        // Dispatch left out: nothing is asked about; the same tick with it asks.
        let out = open()
            .step_passes(&[Input::Tick { now: 1 }], passes::ALL & !passes::DISPATCH)
            .unwrap();
        assert!(out.effects.is_empty());
        let out = open()
            .step_passes(&[Input::Tick { now: 1 }], passes::ALL)
            .unwrap();
        assert_eq!(asked(&out), ["a"]);
        // Only deadlines: a creature past its hard point fails, and nothing else runs.
        let mut e = entry("w", RunStatus::Running);
        e.spec.time_limit = TimeLimit::Minutes(1);
        let mut m = RunMachine::open(WorkflowStatus::Running, vec![e]);
        let mut stop = None;
        for minute in 0..=12 {
            let out = m
                .step_passes(
                    &[Input::Tick {
                        now: minute * 60_000,
                    }],
                    passes::DEADLINES,
                )
                .unwrap();
            if let Some(Effect::CancelSession { why, .. }) = out.effects.first() {
                stop = Some(*why);
                break;
            }
        }
        assert_eq!(
            stop,
            Some(StopCause::Deadline),
            "a creature that works past its hard point is stopped"
        );
    }

    /// `dispatching` and `polling` were two sets, one answer cleared only the first, and the task was not polled again.
    #[test]
    fn a_system_task_whose_question_changed_waits_on_the_new_one_alone() {
        let mut task = entry("s", RunStatus::Ready);
        task.spec.executor = Executor::System;
        let mut m = RunMachine::open(WorkflowStatus::Running, vec![task]);
        let poll = [Effect::PollExecutor {
            task: "s".into(),
            attempt: 1,
        }];
        assert_eq!(
            m.step(&[Input::Tick { now: 1_000 }]).unwrap().effects,
            [Effect::DispatchExecutor {
                task: "s".into(),
                attempt: 1,
            }]
        );
        let running = Input::Observed {
            task: "s".into(),
            status: RunStatus::Running,
        };
        assert_eq!(m.step(&[running]).unwrap().effects, poll);
        let answer = Input::ExecutorObserved {
            task: "s".into(),
            status: RunStatus::Running,
            external_run: None,
        };
        assert_eq!(m.step(std::slice::from_ref(&answer)).unwrap().effects, poll);
        assert_eq!(
            m.step(&[answer.clone(), answer]).unwrap_err(),
            RunError::NotPending("s".into()),
            "one question takes one answer"
        );
    }

    #[test]
    fn a_blocked_task_is_asked_about_once_the_answer_it_waits_on_is_in() {
        let mut task = ready_agent("a", "coder");
        task.spec.release_check = true;
        let config = Config {
            provider_limits: [("p".to_owned(), 0)].into(),
            ..Config::default()
        };
        let mut m = RunMachine::open_with(WorkflowStatus::Running, vec![task], config);
        assert_eq!(
            asked(&m.step(&[Input::Tick { now: 1_000 }]).unwrap()),
            ["a"]
        );
        let blocked = Input::Observed {
            task: "a".into(),
            status: RunStatus::Blocked,
        };
        assert!(m.step(&[blocked]).unwrap().effects.is_empty());
        // The provider has no room, so the task stays Blocked with nothing asked about it any more.
        assert_eq!(
            m.step(&[prepared("a", "p", 1, false)]).unwrap().effects,
            [Effect::CheckRelease {
                task: "a".into(),
                attempt: 1,
                granted: false,
            }]
        );
    }

    #[test]
    fn a_refused_step_leaves_the_machine_as_it_was() {
        let mut held = entry("held", RunStatus::Blocked);
        held.spec.release_check = true;
        let mut m = RunMachine::open(
            WorkflowStatus::Running,
            vec![
                agent("a", RunStatus::Running, "coder"),
                ready_agent("b", "coder"),
                held,
            ],
        );
        m.step(&[Input::Tick { now: 1_000 }]).unwrap();
        let before = format!("{m:?}");
        let inputs = [
            Input::Tick { now: 2_000 },
            Input::Flags {
                paused: true,
                spend_stopped: true,
            },
            Input::Spending {
                caps: Caps {
                    run_cost_micros: Some(1),
                    hourly_micros: Some(1),
                },
                spend: Spend {
                    run_known_micros: 5,
                    ..Spend::default()
                },
            },
            Input::RoleBudget {
                role: "coder".into(),
                budget: Some(1),
            },
            Input::Veto {
                task: "held".into(),
                code: "NO".into(),
                message: "no".into(),
                cancel: false,
            },
            prepared("b", "p", 1, false),
            Input::Stopped {
                task: "a".into(),
                tokens: Some(9),
                refusal: None,
            },
            Input::Keeper(Command::Cancel),
            Input::Undecided {
                task: "nobody".into(),
            },
        ];
        assert_eq!(
            m.step(&inputs).unwrap_err(),
            RunError::UnknownTask("nobody".into())
        );
        assert_eq!(format!("{m:?}"), before);
    }

    #[test]
    fn a_reached_spend_cap_is_named_once() {
        let spending = |run_known_micros, run_unpriced, hourly_known_micros| Input::Spending {
            caps: Caps {
                run_cost_micros: Some(100),
                hourly_micros: Some(10),
            },
            spend: Spend {
                run_known_micros,
                run_unpriced,
                hourly_known_micros,
                hourly_unpriced: false,
            },
        };
        for (input, cap) in [
            (spending(100, true, 10), SpendCap::RunCost),
            (spending(99, true, 10), SpendCap::RunCostUnknown),
            (spending(99, false, 10), SpendCap::Hourly),
        ] {
            let mut m = RunMachine::open(
                WorkflowStatus::AwaitingHuman,
                vec![entry("a", RunStatus::AwaitingApproval)],
            );
            assert_eq!(
                m.step(std::slice::from_ref(&input)).unwrap().effects,
                [Effect::SpendStop(cap)]
            );
            assert!(m.step(&[input]).unwrap().effects.is_empty());
        }
    }

    fn cancelled(out: &StepOutput) -> Vec<&str> {
        out.effects
            .iter()
            .filter_map(|e| match e {
                Effect::CancelSession { task, .. } => Some(task.as_str()),
                _ => None,
            })
            .collect()
    }

    fn taken(ceiling: Option<u64>) -> Config {
        Config {
            takeovers: vec![Takeover {
                role: "antagonist".into(),
                host: "host".into(),
                ceiling,
                host_tokens_at_grant: 100,
                seat: 0,
            }],
            ..Config::default()
        }
    }

    fn hosted(id: &str, status: RunStatus, acting: &str, tokens: u64) -> Entry {
        let mut e = entry(id, status);
        e.spec.executor = Executor::RoleAgent;
        e.spec.budget_role = "host".into();
        e.task.role = acting.into();
        e.task.tokens = tokens;
        e
    }

    #[test]
    fn taken_over_work_is_asked_about_under_the_ceiling_not_the_hosts_spent_budget() {
        let entries = vec![
            hosted("done", RunStatus::Completed, "host", 100),
            hosted("next", RunStatus::Ready, "host", 0),
        ];
        let mut machine = RunMachine::open_with(WorkflowStatus::Running, entries, taken(Some(50)));
        machine.set_role_budget("host".into(), 100);
        let out = machine.step(&[]).expect("step");
        assert_eq!(asked(&out), ["next"]);
        machine
            .step(&[Input::Prepared {
                task: "next".into(),
                provider: "p".into(),
                estimate: 10,
                plan_gate: false,
            }])
            .expect("prepared");
        let out = machine
            .step(&[Input::Started {
                task: "next".into(),
                provider: "p".into(),
                provider_run: "r".into(),
            }])
            .expect("started");
        assert_eq!(machine.entries()[1].task.role, "antagonist");
        assert_eq!(
            out.events[0],
            Event::AgentAssigned {
                task: "next".into(),
                role: "antagonist".into(),
            }
        );
    }

    #[test]
    fn a_spent_ceiling_parks_taken_over_work_and_a_higher_host_budget_does_not_release_it() {
        let entries = vec![
            hosted("done", RunStatus::Completed, "antagonist", 50),
            hosted("next", RunStatus::Ready, "host", 0),
        ];
        let mut machine = RunMachine::open_with(WorkflowStatus::Running, entries, taken(Some(50)));
        let out = machine.step(&[]).expect("step");
        assert!(asked(&out).is_empty());
        assert_eq!(machine.entries()[1].task.status, RunStatus::Blocked);
        assert_eq!(machine.entries()[1].task.role, "antagonist");
        let out = machine
            .step(&[Input::RoleBudget {
                role: "host".into(),
                budget: Some(1_000),
            }])
            .expect("idle");
        assert!(out.deltas.is_empty(), "no flapping: {:?}", out.deltas);
    }

    #[test]
    fn what_the_host_spends_after_the_grant_comes_out_of_the_ceiling_in_the_same_step() {
        let entries = vec![
            hosted("theirs", RunStatus::Running, "host", 100),
            hosted("taken", RunStatus::Running, "antagonist", 30),
        ];
        let mut machine = RunMachine::open_with(WorkflowStatus::Running, entries, taken(Some(50)));
        let out = machine.step_passes(&[], passes::STOPS).expect("under");
        assert!(out.effects.is_empty());
        // The host's running work spends 20 more: 30 left, and the Antagonist has used all 30.
        machine.entries[0].task.tokens = 120;
        let out = machine.step_passes(&[], passes::STOPS).expect("over");
        assert_eq!(cancelled(&out), ["taken"]);
    }

    #[test]
    fn two_takeovers_spend_one_total_of_both_ceilings() {
        let mut config = taken(Some(50));
        config.takeovers.push(Takeover {
            role: "antagonist".into(),
            host: "other".into(),
            ceiling: Some(30),
            host_tokens_at_grant: 0,
            seat: 1,
        });
        let entries = vec![
            hosted("done", RunStatus::Completed, "antagonist", 60),
            hosted("next", RunStatus::Ready, "host", 0),
        ];
        let mut machine = RunMachine::open_with(WorkflowStatus::Running, entries, config);
        let out = machine.step(&[]).expect("step");
        assert_eq!(asked(&out), ["next"]);
    }

    #[test]
    fn a_takeover_with_no_ceiling_leaves_the_acting_role_on_its_own_budget() {
        let entries = vec![
            hosted("done", RunStatus::Completed, "antagonist", 40),
            hosted("next", RunStatus::Ready, "host", 0),
        ];
        let mut machine = RunMachine::open_with(WorkflowStatus::Running, entries, taken(None));
        machine.set_role_budget("antagonist".into(), 40);
        machine.step(&[]).expect("step");
        assert_eq!(machine.entries()[1].task.status, RunStatus::Blocked);
    }
}
