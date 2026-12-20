//! `WorkflowEngine.deriveWorkflowStatus` (`shared/.../workflow/WorkflowEngine.kt`): what a run is, given what its tasks are.
//! Runs after every state change of a live run.

use super::readiness::RunStatus;

/// Kotlin `WorkflowRunStatus`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum WorkflowStatus {
    /// `Created`.
    Created,
    /// `Running`.
    Running,
    /// `AwaitingHuman`.
    AwaitingHuman,
    /// `Completed`.
    Completed,
    /// `Failed`.
    Failed,
    /// `Cancelled`.
    Cancelled,
}

impl WorkflowStatus {
    /// A run that ended stays as it is.
    pub fn is_terminal(self) -> bool {
        matches!(self, Self::Completed | Self::Failed | Self::Cancelled)
    }
}

/// One task run, as far as the derivation reads it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct TaskFact {
    /// `TaskRun.status`.
    pub status: RunStatus,
    /// `blockingReason.code == OPTIONAL_STEP_SKIPPED`: an optional creature set aside for good.
    pub optional_skipped: bool,
}

/// The status of a run whose status is `current` and whose task runs are `tasks`.
///
/// An optional creature set aside for good (`handleFailure` marked it) is neither a failure nor unfinished work, so it
/// counts as Cancelled; one that has only just failed, with its retry decision still to come, is still a failure.
pub fn derive(current: WorkflowStatus, tasks: &[TaskFact]) -> WorkflowStatus {
    if current.is_terminal() {
        return current;
    }
    let statuses = || {
        tasks.iter().map(|t| {
            if t.status == RunStatus::Failed && t.optional_skipped {
                RunStatus::Cancelled
            } else {
                t.status
            }
        })
    };
    let any_tasks = !tasks.is_empty();
    if any_tasks && statuses().all(|s| s == RunStatus::Cancelled) {
        WorkflowStatus::Cancelled
    } else if any_tasks
        && statuses().all(|s| matches!(s, RunStatus::Completed | RunStatus::Cancelled))
    {
        WorkflowStatus::Completed
    } else if statuses().any(|s| matches!(s, RunStatus::AwaitingApproval | RunStatus::Escalated)) {
        WorkflowStatus::AwaitingHuman
    } else if statuses().any(|s| s == RunStatus::Failed) {
        WorkflowStatus::Failed
    } else {
        WorkflowStatus::Running
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn t(status: RunStatus) -> TaskFact {
        TaskFact {
            status,
            optional_skipped: false,
        }
    }

    #[test]
    fn a_finished_run_stays_as_it_is() {
        assert_eq!(
            derive(WorkflowStatus::Failed, &[t(RunStatus::Completed)]),
            WorkflowStatus::Failed
        );
    }

    #[test]
    fn all_cancelled_is_cancelled_and_completed_with_cancelled_is_completed() {
        let run = WorkflowStatus::Running;
        assert_eq!(
            derive(run, &[t(RunStatus::Cancelled)]),
            WorkflowStatus::Cancelled
        );
        assert_eq!(
            derive(run, &[t(RunStatus::Completed), t(RunStatus::Cancelled)]),
            WorkflowStatus::Completed
        );
        assert_eq!(derive(run, &[]), WorkflowStatus::Running);
    }

    #[test]
    fn a_waiting_person_outranks_a_failure_and_an_optional_skip_is_not_one() {
        let run = WorkflowStatus::Running;
        assert_eq!(
            derive(run, &[t(RunStatus::Failed), t(RunStatus::AwaitingApproval)]),
            WorkflowStatus::AwaitingHuman
        );
        let skipped = TaskFact {
            status: RunStatus::Failed,
            optional_skipped: true,
        };
        assert_eq!(
            derive(run, &[skipped, t(RunStatus::Completed)]),
            WorkflowStatus::Completed
        );
        assert_eq!(
            derive(run, &[t(RunStatus::Failed), t(RunStatus::Running)]),
            WorkflowStatus::Failed
        );
    }
}
