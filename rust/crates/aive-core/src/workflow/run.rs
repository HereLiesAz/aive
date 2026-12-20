//! The run machine of docs/RUST-ENGINE-RUNLOOP.md: one state machine per live workflow run. It is fed
//! inputs and answers with deltas, events and effects; it never calls out, reads no clock and does no I/O.
//!
//! Slice 0 (this file's first form) is the rails: [`RunMachine::open`] takes a run as flat facts, [`RunMachine::snapshot`]
//! renders it back, and [`RunMachine::step`] with no input that changes anything answers with nothing (an idle cycle is
//! zero work and `persist == false`, invariant 2 of the design). The rules arrive with slices 2 to 4.

use super::cancel::cancelled_flags;
use super::graph::Condition;
use super::readiness::{self, Definition, RunState, RunStatus, RunTask, Settlement, Why};
use super::status::{self, TaskFact, WorkflowStatus};
use super::transitions::can_transition;
use std::collections::{BTreeMap, BTreeSet};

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
}

/// One task's run and definition together, in run order.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Entry {
    /// The run state.
    pub task: Task,
    /// The definition facts.
    pub spec: Spec,
}

/// An input to a step. Slice 0 has only the clock.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Input {
    /// The clock. The machine never reads one.
    Tick {
        /// Epoch milliseconds.
        now: i64,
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
    /// the task stays Blocked with the code and message.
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

/// A journal entry the machine asks Kotlin to append, in decision order.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Event {
    /// The kind, as Kotlin names its `WorkflowEvent`.
    pub kind: String,
    /// The task it is about, empty for the run.
    pub task: String,
}

/// Something the outside world is asked to do.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Effect {
    /// The kind.
    pub kind: String,
    /// The task it is for.
    pub task: String,
    /// The attempt it is for.
    pub attempt: u32,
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

/// The machine of one run.
#[derive(Clone, Debug)]
pub struct RunMachine {
    status: WorkflowStatus,
    entries: Vec<Entry>,
    now: i64,
    /// Role token budgets; a role not in the map has none.
    budgets: BTreeMap<String, u64>,
    /// Journal entries of the step in progress.
    events: Vec<Event>,
    /// Tasks that failed in this step's reconcile or stops: their failure policy has not run.
    fresh_failed: BTreeSet<String>,
    /// Tasks a `CheckRelease` was asked for and Kotlin has not answered.
    pending: BTreeSet<String>,
}

impl RunMachine {
    /// Opens a machine over a run held as flat facts, in run order.
    pub fn open(status: WorkflowStatus, entries: Vec<Entry>) -> Self {
        Self {
            status,
            entries,
            now: 0,
            budgets: BTreeMap::new(),
            events: Vec::new(),
            fresh_failed: BTreeSet::new(),
            pending: BTreeSet::new(),
        }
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
    pub fn step(&mut self, inputs: &[Input]) -> Result<StepOutput, RunError> {
        let mut next = self.clone();
        next.events.clear();
        next.fresh_failed.clear();
        let live = !next.status.is_terminal();
        for input in inputs {
            next.apply(input, live)?;
        }
        let mut effects = Vec::new();
        if live {
            next.release_budget_holds();
        }
        next.stop_over_budget(&mut effects);
        next.stop_over_allowance(&mut effects);
        for id in std::mem::take(&mut next.fresh_failed) {
            if let Ok(at) = next.index(&id) {
                if next.entries[at].task.status == RunStatus::Failed {
                    next.entries[at].task.undecided_failure = true;
                }
            }
        }
        next.settle(&mut effects);
        let status = status::derive(next.status, &next.facts());
        if status != next.status {
            match status {
                WorkflowStatus::Completed => next.events.push(event("WorkflowCompleted", "")),
                WorkflowStatus::Cancelled => next.events.push(event("WorkflowCancelled", "")),
                _ => {}
            }
        }
        next.status = status;
        let mut out = next.diff(self);
        out.effects = effects;
        out.events = std::mem::take(&mut next.events);
        *self = next;
        Ok(out)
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
            Input::Stopped { task, tokens } => {
                let at = self.index(task)?;
                if let Some(t) = tokens {
                    self.entries[at].task.tokens += t;
                    self.events.push(event("ProviderUsageRecorded", task));
                }
            }
            Input::Tick { now } => self.now = *now,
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
                if !self.pending.remove(task) {
                    return Err(RunError::NotPending(task.clone()));
                }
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
                if !self.pending.remove(task) {
                    return Err(RunError::NotPending(task.clone()));
                }
                let t = &mut self.entries[at].task;
                if *cancel {
                    t.status = RunStatus::Cancelled;
                }
                t.code.clone_from(code);
                t.message.clone_from(message);
            }
        }
        Ok(())
    }

    fn require_live(&self) -> Result<(), RunError> {
        if self.status.is_terminal() {
            Err(RunError::RunFinished)
        } else {
            Ok(())
        }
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
                    self.events.push(event("TaskFailed", task));
                    self.events.push(event("WorkflowFailed", ""));
                    self.status = WorkflowStatus::Failed;
                }
            }
            Command::EscalateTimedOut { task, .. } => {
                let at = self.index(task)?;
                self.move_to(at, RunStatus::Escalated)?;
                self.events.push(event("HumanDecisionRequired", task));
                self.events.push(event("TaskEscalated", task));
                self.status = WorkflowStatus::AwaitingHuman;
            }
            Command::EscalateOutcomeUncertain { task, reason } => {
                let at = self.index(task)?;
                self.move_to(at, RunStatus::Escalated)?;
                self.events.push(event("HumanDecisionRequired", task));
                self.events.push(event("TaskEscalated", task));
                set_reason(&mut self.entries[at].task, "OUTCOME_UNCERTAIN", reason);
                self.status = WorkflowStatus::AwaitingHuman;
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
                self.events.push(event("TaskCompleted", task));
                let t = &mut self.entries[at].task;
                t.status = RunStatus::Completed;
                t.code.clear();
            }
            Command::Cancel => {
                let statuses: Vec<RunStatus> = self.entries.iter().map(|e| e.task.status).collect();
                if let Some(flags) = cancelled_flags(self.status, &statuses) {
                    for (e, flag) in self.entries.iter_mut().zip(flags) {
                        if flag {
                            e.task.status = RunStatus::Cancelled;
                            self.events.push(event("TaskCancelled", &e.task.id));
                        }
                    }
                    self.events.push(event("WorkflowCancelled", ""));
                    self.status = WorkflowStatus::Cancelled;
                }
            }
        }
        Ok(())
    }

    /// `releaseRoleBudgetHolds`: a task parked for a spent role budget is Ready once its role has budget again.
    fn release_budget_holds(&mut self) {
        for at in 0..self.entries.len() {
            let t = &self.entries[at].task;
            if t.status != RunStatus::Blocked || t.code != "ROLE_BUDGET_SPENT" {
                continue;
            }
            let spent = !t.role.is_empty()
                && self
                    .budgets
                    .get(&t.role)
                    .is_some_and(|&b| self.role_tokens(&t.role) >= b);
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
            self.events.push(event("ProviderUsageRecorded", &obs.task));
        }
        if obs.verdict == Verdict::Rejected && previous != RunStatus::Failed {
            self.events.push(event("VerificationFailed", &obs.task));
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
                self.events.push(event("ArtifactCreated", &obs.task));
            }
        }
        if safe == RunStatus::Completed && previous != RunStatus::Completed {
            self.events.push(event("TaskCompleted", &obs.task));
        }
        next.artifacts = merged;
        next.status = safe;
        match obs.verdict {
            Verdict::Pass => {}
            Verdict::GateTurnedBack => set_reason(&mut next, "gate-verdict-blocked", &obs.message),
            Verdict::ContractViolated => {
                set_reason(&mut next, "OUTPUT_CONTRACT_VIOLATION", &obs.message);
            }
            Verdict::Rejected => set_reason(&mut next, "TASK_OUTPUT_REJECTED", &obs.message),
        }
        if safe == RunStatus::Failed && previous != RunStatus::Failed {
            self.fresh_failed.insert(obs.task.clone());
        }
        self.entries[at].task = next;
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
            let Some(&budget) = self.budgets.get(&t.role) else {
                continue;
            };
            if self.role_tokens(&t.role) < budget {
                continue;
            }
            let t = &mut self.entries[at].task;
            effects.push(Effect {
                kind: "CancelSession".to_owned(),
                task: t.id.clone(),
                attempt: t.attempt,
            });
            t.status = RunStatus::Blocked;
            t.attempt += 1;
            t.held_attempts += 1;
            set_reason(t, "ROLE_BUDGET_SPENT", "");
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
            effects.push(Effect {
                kind: "CancelSession".to_owned(),
                task: t.id.clone(),
                attempt: t.attempt,
            });
            t.status = RunStatus::Failed;
            set_reason(t, "STEP_ALLOWANCE_EXCEEDED", "");
            self.fresh_failed.insert(t.id.clone());
        }
    }

    fn facts(&self) -> Vec<TaskFact> {
        self.entries
            .iter()
            .map(|e| TaskFact {
                status: e.task.status,
                optional_skipped: e.task.code == OPTIONAL_STEP_SKIPPED,
            })
            .collect()
    }

    /// `refreshReadiness`'s dependency half, repeated until nothing moves (a skipped branch settles what waits on it).
    fn settle(&mut self, effects: &mut Vec<Effect>) {
        loop {
            let tasks: Vec<RunTask> = self
                .entries
                .iter()
                .map(|e| RunTask {
                    id: e.task.id.clone(),
                    run: Some(RunState {
                        status: e.task.status,
                        why: why(&e.task.code),
                        undecided_failure: e.task.undecided_failure,
                    }),
                    definition: Some(Definition {
                        depends_on: e.spec.depends_on.clone(),
                        condition: e.spec.condition.clone(),
                        human_approval: e.spec.human_approval,
                    }),
                })
                .collect();
            let mut moved = false;
            for (at, settlement) in readiness::settle(&tasks) {
                let entry = &mut self.entries[at];
                match settlement {
                    Settlement::Waiting => {}
                    Settlement::Met {
                        granted_approval_ancestor,
                    } => {
                        if entry.spec.release_check {
                            if self.pending.insert(entry.task.id.clone()) {
                                effects.push(Effect {
                                    kind: if granted_approval_ancestor {
                                        "CheckReleaseGranted"
                                    } else {
                                        "CheckRelease"
                                    }
                                    .to_owned(),
                                    task: entry.task.id.clone(),
                                    attempt: entry.task.attempt,
                                });
                            }
                        } else {
                            entry.task.status = RunStatus::Ready;
                            entry.task.code.clear();
                            entry.task.message.clear();
                            moved = true;
                        }
                    }
                    Settlement::Unreachable => {
                        entry.task.status = RunStatus::Cancelled;
                        entry.task.code = CONDITION_NOT_MET.to_owned();
                        entry.task.message.clear();
                        moved = true;
                    }
                }
            }
            if !moved {
                break;
            }
        }
    }

    /// What changed between `before` and `self`, as a step's output.
    fn diff(&self, before: &Self) -> StepOutput {
        let mut out = StepOutput::default();
        for (now, was) in self.entries.iter().zip(&before.entries) {
            let mut delta = Delta {
                task: now.task.id.clone(),
                ..Delta::default()
            };
            if now.task.status != was.task.status {
                delta.status = Some(now.task.status);
            }
            if now.task.code != was.task.code {
                delta.code = Some(now.task.code.clone());
            }
            if now.task.message != was.task.message {
                delta.message = Some(now.task.message.clone());
            }
            if now.task.attempt != was.task.attempt {
                delta.attempt = Some(now.task.attempt);
            }
            if now.task.held_attempts != was.task.held_attempts {
                delta.held_attempts = Some(now.task.held_attempts);
            }
            if now.task.timed_out_attempts != was.task.timed_out_attempts {
                delta.timed_out_attempts = Some(now.task.timed_out_attempts);
            }
            if now.task.tokens != was.task.tokens {
                delta.tokens = Some(now.task.tokens);
            }
            if now.task.artifacts != was.task.artifacts {
                delta.artifact_ids =
                    Some(now.task.artifacts.iter().map(|a| a.id.clone()).collect());
            }
            if delta
                != (Delta {
                    task: delta.task.clone(),
                    ..Delta::default()
                })
            {
                out.deltas.push(delta);
            }
        }
        if self.status != before.status {
            out.run_status = Some(self.status);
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
                " {}:{}:{}:{}:{}:{}:{}:{}:{}:{}",
                t.id,
                status_name(t.status),
                t.attempt,
                dash(&t.code),
                dash(&t.message.replace(' ', "_")),
                u8::from(t.undecided_failure),
                t.tokens,
                t.held_attempts,
                t.timed_out_attempts,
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

const STOPPABLE: [RunStatus; 3] = [
    RunStatus::Planning,
    RunStatus::Running,
    RunStatus::Verifying,
];

fn event(kind: &str, task: &str) -> Event {
    Event {
        kind: kind.to_owned(),
        task: task.to_owned(),
    }
}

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

/// Blocking code: a branch not taken.
pub const CONDITION_NOT_MET: &str = "CONDITION_NOT_MET";
/// Blocking code: an optional step set aside for good.
pub const OPTIONAL_STEP_SKIPPED: &str = "OPTIONAL_STEP_SKIPPED";

/// The reduction of a blocking code the settling reads.
fn why(code: &str) -> Why {
    match code {
        "EXECUTOR_INTEGRATION_UNAVAILABLE" | "ROLE_BUDGET_SPENT" | "SPEND_CAP_STOP" => Why::Held,
        CONDITION_NOT_MET => Why::ConditionNotMet,
        "APPROVAL_NOT_GRANTED" => Why::ApprovalNotGranted,
        OPTIONAL_STEP_SKIPPED => Why::OptionalSkipped,
        _ => Why::Other,
    }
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
            },
            spec: Spec {
                id: id.into(),
                depends_on: Vec::new(),
                condition: Condition::Always,
                human_approval: false,
                release_check: false,
                allowance: None,
            },
        }
    }

    #[test]
    fn a_snapshot_lists_tasks_sorted_by_id_whatever_the_run_order() {
        let machine = RunMachine::open(
            WorkflowStatus::Running,
            vec![entry("b", RunStatus::Ready), entry("a", RunStatus::Blocked)],
        );
        assert_eq!(
            machine.snapshot(),
            "run=Running a:Blocked:1:-:-:0:0:0:0:- b:Ready:1:-:-:0:0:0:0:-"
        );
    }

    #[test]
    fn an_idle_step_changes_nothing_and_asks_nothing() {
        let mut machine = RunMachine::open(
            WorkflowStatus::Running,
            vec![entry("a", RunStatus::Running)],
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
}
