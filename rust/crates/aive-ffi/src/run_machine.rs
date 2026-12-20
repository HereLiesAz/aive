//! The run machine (`aive_core::workflow::run`, docs/RUST-ENGINE-RUNLOOP.md) across the boundary: one object per live run,
//! four calls (`open`, `step`, `snapshot`, and dropping it). Records cross flat and by copy; the machine never calls back.

use std::sync::{Arc, Mutex};

use aive_core::workflow::run::{
    Artifact, Command, Entry, Input, Observation, RunError, RunMachine, SessionStatus, Spec,
    StepOutput, Task, Verdict,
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
}

/// An input to one step.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum RunStepInput {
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
    /// The artifact ids now (in order), when the artifacts changed.
    pub artifact_ids: Option<Vec<String>>,
}

/// A journal entry to append.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RunEvent {
    /// The kind, as Kotlin names its `WorkflowEvent`.
    pub kind: String,
    /// The task, empty for the run.
    pub task: String,
}

/// Something for Kotlin to do.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RunEffect {
    /// The kind.
    pub kind: String,
    /// The task.
    pub task: String,
    /// The attempt.
    pub attempt: u32,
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
    ) -> Arc<Self> {
        let entries = tasks
            .into_iter()
            .map(|t| Entry {
                spec: Spec {
                    id: t.id.clone(),
                    depends_on: t.depends_on,
                    condition: condition_of(t.condition, t.condition_target),
                    human_approval: t.human_approval,
                    release_check: t.release_check,
                    allowance: t.allowance,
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
                },
            })
            .collect();
        let mut machine = RunMachine::open(status.into(), entries);
        for b in role_budgets {
            machine
                .step(&[Input::RoleBudget {
                    role: b.role,
                    budget: Some(b.budget),
                }])
                .expect("a budget names no task");
        }
        Arc::new(Self {
            machine: Mutex::new(machine),
        })
    }

    /// Advances the run by `inputs`: one crossing per cycle. A refused input leaves the machine as it was.
    pub fn step(&self, inputs: Vec<RunStepInput>) -> Result<RunStepOutput, FfiError> {
        let inputs: Vec<Input> = inputs
            .into_iter()
            .map(|i| match i {
                RunStepInput::Tick { now } => Input::Tick { now },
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
                RunStepInput::Stopped { task, tokens } => Input::Stopped { task, tokens },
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
        let out = self
            .machine
            .lock()
            .map_err(|_| refused("the run machine's lock was poisoned"))?
            .step(&inputs)
            .map_err(run_error)?;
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
                artifact_ids: d.artifact_ids,
            })
            .collect(),
        run_status: out.run_status.map(Into::into),
        events: out
            .events
            .into_iter()
            .map(|e| RunEvent {
                kind: e.kind,
                task: e.task,
            })
            .collect(),
        effects: out
            .effects
            .into_iter()
            .map(|e| RunEffect {
                kind: e.kind,
                task: e.task,
                attempt: e.attempt,
            })
            .collect(),
        persist: out.persist,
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
        }
    }

    #[test]
    fn a_finished_dependency_releases_what_waits_and_a_vetoed_release_is_asked_about() {
        let mut a = task("a", TaskRunStatusKind::Completed);
        a.attempt = 1;
        let mut b = task("b", TaskRunStatusKind::Blocked);
        b.depends_on = vec!["a".into()];
        b.release_check = true;
        let machine =
            NativeRunMachine::open(WorkflowRunStatusKind::Running, vec![a, b], Vec::new());
        let out = machine.step(vec![RunStepInput::Tick { now: 1 }]).unwrap();
        assert_eq!(out.effects.len(), 1);
        assert_eq!(out.effects[0].kind, "CheckRelease");
        assert!(machine
            .step(vec![RunStepInput::Release { task: "zz".into() }])
            .is_err());
        let out = machine
            .step(vec![RunStepInput::Release { task: "b".into() }])
            .unwrap();
        assert_eq!(out.deltas[0].status, Some(TaskRunStatusKind::Ready));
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
        assert_eq!(out.effects[0].kind, "CancelSession");
        assert_eq!(out.deltas[0].status, Some(TaskRunStatusKind::Blocked));
        assert_eq!(out.deltas[0].held_attempts, Some(1));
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
    fn an_opened_machine_snapshots_and_an_idle_step_changes_nothing() {
        let machine = NativeRunMachine::open(
            WorkflowRunStatusKind::Running,
            vec![
                task("b", TaskRunStatusKind::Ready),
                task("a", TaskRunStatusKind::Running),
            ],
            Vec::new(),
        );
        let before = machine.snapshot().unwrap();
        assert_eq!(
            before,
            "run=Running a:Running:1:-:-:0:0:0:0:- b:Ready:1:-:-:0:0:0:0:-"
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
