//! `cancelledRunView` (`shared/.../workflow/WorkflowEngine.kt`): what a run is once cancelled. Pure; the engine adds the
//! journal entries, and a caller that must know whether a cancelled run could still be used asks it before stopping anything.

use super::readiness::RunStatus;
use super::status::WorkflowStatus;

/// Which tasks of a run become Cancelled when the run is cancelled, one flag per task in `tasks` order, or `None` when
/// the run already ended (`Completed`, `Failed` or `Cancelled`) and is returned as it is. A task that completed or failed
/// keeps its status; every other task, finished or not, is Cancelled.
pub fn cancelled_flags(run: WorkflowStatus, tasks: &[RunStatus]) -> Option<Vec<bool>> {
    if run.is_terminal() {
        return None;
    }
    Some(
        tasks
            .iter()
            .map(|s| !matches!(s, RunStatus::Completed | RunStatus::Failed))
            .collect(),
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_unfinished_work_is_cancelled() {
        let tasks = [
            RunStatus::Completed,
            RunStatus::Running,
            RunStatus::Failed,
            RunStatus::Blocked,
            RunStatus::Escalated,
            RunStatus::Cancelled,
        ];
        assert_eq!(
            cancelled_flags(WorkflowStatus::Running, &tasks),
            Some(vec![false, true, false, true, true, true])
        );
        assert_eq!(cancelled_flags(WorkflowStatus::Running, &[]), Some(vec![]));
    }

    #[test]
    fn a_run_that_ended_is_left_alone() {
        for ended in [
            WorkflowStatus::Completed,
            WorkflowStatus::Failed,
            WorkflowStatus::Cancelled,
        ] {
            assert_eq!(cancelled_flags(ended, &[RunStatus::Running]), None);
        }
        assert!(cancelled_flags(WorkflowStatus::AwaitingHuman, &[RunStatus::Running]).is_some());
    }
}
