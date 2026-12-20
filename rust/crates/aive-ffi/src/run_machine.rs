//! The run machine (`aive_core::workflow::run`, docs/RUST-ENGINE-RUNLOOP.md) across the boundary: one object per live run,
//! four calls (`open`, `step`, `snapshot`, and dropping it). Records cross flat and by copy; the machine never calls back.

use std::sync::{Arc, Mutex};

use aive_core::workflow::run::{Entry, Input, RunError, RunMachine, Spec, StepOutput, Task};

use crate::workflow::{condition_of, ConditionKind, TaskRunStatusKind, WorkflowRunStatusKind};
use crate::FfiError;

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
}

/// An input to one step.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum RunStepInput {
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
    pub fn open(status: WorkflowRunStatusKind, tasks: Vec<RunMachineTask>) -> Arc<Self> {
        let entries = tasks
            .into_iter()
            .map(|t| Entry {
                spec: Spec {
                    id: t.id.clone(),
                    depends_on: t.depends_on,
                    condition: condition_of(t.condition, t.condition_target),
                    human_approval: t.human_approval,
                    release_check: t.release_check,
                },
                task: Task {
                    id: t.id,
                    status: t.status.into(),
                    attempt: t.attempt,
                    code: t.code,
                    message: t.message,
                    undecided_failure: t.undecided_failure,
                },
            })
            .collect();
        Arc::new(Self {
            machine: Mutex::new(RunMachine::open(status.into(), entries)),
        })
    }

    /// Advances the run by `inputs`: one crossing per cycle. A refused input leaves the machine as it was.
    pub fn step(&self, inputs: Vec<RunStepInput>) -> Result<RunStepOutput, FfiError> {
        let inputs: Vec<Input> = inputs
            .into_iter()
            .map(|i| match i {
                RunStepInput::Tick { now } => Input::Tick { now },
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
        }
    }

    #[test]
    fn a_finished_dependency_releases_what_waits_and_a_vetoed_release_is_asked_about() {
        let mut a = task("a", TaskRunStatusKind::Completed);
        a.attempt = 1;
        let mut b = task("b", TaskRunStatusKind::Blocked);
        b.depends_on = vec!["a".into()];
        b.release_check = true;
        let machine = NativeRunMachine::open(WorkflowRunStatusKind::Running, vec![a, b]);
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
    fn an_opened_machine_snapshots_and_an_idle_step_changes_nothing() {
        let machine = NativeRunMachine::open(
            WorkflowRunStatusKind::Running,
            vec![
                task("b", TaskRunStatusKind::Ready),
                task("a", TaskRunStatusKind::Running),
            ],
        );
        let before = machine.snapshot().unwrap();
        assert_eq!(before, "run=Running a:Running:1:-:-:0 b:Ready:1:-:-:0");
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
