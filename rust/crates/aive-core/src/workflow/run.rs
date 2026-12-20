//! The run machine of docs/RUST-ENGINE-RUNLOOP.md: one state machine per live workflow run. It is fed
//! inputs and answers with deltas, events and effects; it never calls out, reads no clock and does no I/O.
//!
//! Slice 0 (this file's first form) is the rails: [`RunMachine::open`] takes a run as flat facts, [`RunMachine::snapshot`]
//! renders it back, and [`RunMachine::step`] with no input that changes anything answers with nothing (an idle cycle is
//! zero work and `persist == false`, invariant 2 of the design). The rules arrive with slices 2 to 4.

use super::graph::Condition;
use super::readiness::RunStatus;
use super::status::WorkflowStatus;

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
}

/// The machine of one run.
#[derive(Clone, Debug)]
pub struct RunMachine {
    status: WorkflowStatus,
    entries: Vec<Entry>,
    now: i64,
}

impl RunMachine {
    /// Opens a machine over a run held as flat facts, in run order.
    pub fn open(status: WorkflowStatus, entries: Vec<Entry>) -> Self {
        Self {
            status,
            entries,
            now: 0,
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

    /// Advances the run by `inputs`. Atomic: a refused input leaves the machine as it was.
    pub fn step(&mut self, inputs: &[Input]) -> Result<StepOutput, RunError> {
        let mut next = self.clone();
        for input in inputs {
            match input {
                Input::Tick { now } => next.now = *now,
            }
        }
        let out = next.diff(self);
        *self = next;
        Ok(out)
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
            if delta.status.is_some() || delta.code.is_some() || delta.message.is_some() {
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
                " {}:{}:{}:{}:{}:{}",
                t.id,
                status_name(t.status),
                t.attempt,
                dash(&t.code),
                dash(&t.message.replace(' ', "_")),
                u8::from(t.undecided_failure),
            ));
        }
        text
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
            },
            spec: Spec {
                id: id.into(),
                depends_on: Vec::new(),
                condition: Condition::Always,
                human_approval: false,
                release_check: false,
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
            "run=Running a:Blocked:1:-:-:0 b:Ready:1:-:-:0"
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
}
