//! The dependency half of `WorkflowRunFactory.refreshReadiness`
//! (`shared/.../workflow/WorkflowRunFactory.kt`): for every blocked task, are its dependencies and condition
//! settled so that it may run, will it never run, or is it still waiting.
//!
//! This is the part of the scheduler that runs on every dispatch cycle over the whole run and is pure. What stays in
//! Kotlin is what needs its objects: the missing-input text, the check-work refusal, the policy decisions that
//! cancel an unapproved mutation (with their messages) and building the new `TaskRun`. Kotlin asks this for
//! [`Settlement`]s and applies them.

use super::graph::{gated_by, Condition};
use std::collections::{HashMap, HashSet};

/// `TaskRunStatus`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum RunStatus {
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

impl RunStatus {
    /// Kotlin `TaskRunStatus.isTerminal`: no more work will happen on its own.
    pub fn is_terminal(self) -> bool {
        matches!(
            self,
            Self::Completed | Self::Failed | Self::Escalated | Self::Cancelled
        )
    }
}

/// The `blockingReason.code` of a task run, reduced to the codes the settling reads.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Why {
    /// No reason, or a code the settling does not read.
    Other,
    /// Held by something other than its dependencies: `EXECUTOR_INTEGRATION_UNAVAILABLE`, `ROLE_BUDGET_SPENT` or
    /// `SPEND_CAP_STOP`, or `OUTPUT_QUARANTINE_PENDING` (an input awaits the queen). Only what set it releases it.
    Held,
    /// `CONDITION_NOT_MET`: a branch not taken.
    ConditionNotMet,
    /// `APPROVAL_NOT_GRANTED`: a change nobody approved.
    ApprovalNotGranted,
    /// `OPTIONAL_STEP_SKIPPED`: an optional step set aside for good.
    OptionalSkipped,
}

/// A task's definition, as far as settling reads it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Definition {
    /// `dependsOn`, without repeats.
    pub depends_on: Vec<String>,
    /// `condition`.
    pub condition: Condition,
    /// `executor is TaskExecutor.HumanApproval`.
    pub human_approval: bool,
}

/// A task run's state, as far as settling reads it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct RunState {
    /// `TaskRun.status`.
    pub status: RunStatus,
    /// `TaskRun.blockingReason.code`, reduced.
    pub why: Why,
    /// In `undecidedFailures`: just marked Failed, failure policy not run yet, so for what waits on it it is still working.
    pub undecided_failure: bool,
}

/// One task of a run: its run, if the run has one, and its definition, if the workflow still has one. Kotlin reads the two
/// through different maps (`WorkflowRun.taskRuns`, the definition's tasks by id), so either may be missing.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RunTask {
    /// The task's id.
    pub id: String,
    /// The run, `None` when the run has no such task.
    pub run: Option<RunState>,
    /// The definition, `None` when the definition has no such task.
    pub definition: Option<Definition>,
}

/// What the dependencies say about one blocked task.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Settlement {
    /// Still waiting.
    Waiting,
    /// It may run. `granted_approval_ancestor`: a human-approval task upstream of it completed.
    Met {
        /// A human-approval task upstream was actually granted.
        granted_approval_ancestor: bool,
    },
    /// It can never run: skip it.
    Unreachable,
}

/// The settlement of every blocked task that a dependency edge can still move, in `tasks` order, as `(index into tasks,
/// settlement)`. A task that is not blocked, is held for another reason, or has no definition has no entry in the answer
/// (Kotlin leaves it as it is).
pub fn settle(tasks: &[RunTask]) -> Vec<(usize, Settlement)> {
    // What a dependency or condition target looks like to what waits on it: `undecidedFailures`, a Failed task still
    // deciding, counts as Running.
    let outcome = |s: &RunState| {
        if s.undecided_failure && s.status == RunStatus::Failed {
            RunStatus::Running
        } else {
            s.status
        }
    };
    let by_id: HashMap<&str, &RunState> = tasks
        .iter()
        .filter_map(|t| t.run.as_ref().map(|r| (t.id.as_str(), r)))
        .collect();
    let skipped_optional =
        |s: &RunState| outcome(s) == RunStatus::Failed && s.why == Why::OptionalSkipped;
    let skipped_branch = |s: &RunState| {
        (outcome(s) == RunStatus::Cancelled && s.why == Why::ConditionNotMet) || skipped_optional(s)
    };
    let failure_outcome = |s: &RunState| match outcome(s) {
        RunStatus::Failed | RunStatus::Escalated => true,
        RunStatus::Cancelled => !matches!(s.why, Why::ConditionNotMet | Why::ApprovalNotGranted),
        _ => false,
    };

    let mut found: Vec<(usize, Settlement)> = Vec::new();
    let mut gated: Option<HashSet<&str>> = None;
    for (at, task) in tasks.iter().enumerate() {
        let Some(run) = &task.run else { continue };
        if run.status != RunStatus::Blocked || run.why == Why::Held {
            continue;
        }
        let Some(definition) = &task.definition else {
            continue;
        };
        let dependencies: Vec<&RunState> = definition
            .depends_on
            .iter()
            .filter_map(|d| by_id.get(d.as_str()).copied())
            .collect();
        let all_terminal = dependencies.len() == definition.depends_on.len()
            && dependencies.iter().all(|d| outcome(d).is_terminal());
        let all_completed_or_skipped = all_terminal
            && dependencies
                .iter()
                .all(|d| outcome(d) == RunStatus::Completed || skipped_branch(d));
        let any_completed = dependencies.is_empty()
            || dependencies
                .iter()
                .any(|d| outcome(d) == RunStatus::Completed || skipped_optional(d));
        let target = definition
            .condition
            .target()
            .and_then(|t| by_id.get(t).copied());
        let condition_settled = all_terminal && target.is_none_or(|t| outcome(t).is_terminal());
        let met = match &definition.condition {
            Condition::Always => all_completed_or_skipped && any_completed,
            Condition::OnAnyOutcome(_) => condition_settled && target.is_some(),
            Condition::OnFailure(_) => condition_settled && target.is_some_and(failure_outcome),
        };
        let unreachable = if definition.condition == Condition::Always {
            all_terminal
                && !met
                && dependencies.iter().all(|d| {
                    outcome(d) == RunStatus::Completed
                        || outcome(d) == RunStatus::Cancelled
                        || skipped_optional(d)
                })
        } else {
            condition_settled && !met
        };
        let settlement = if met {
            // `hasGrantedApprovalAncestor` walks the definitions (a task with a definition and no run is passed
            // through) and reads approvals from the run as it stands, not the undecided-failure view.
            let gated = gated.get_or_insert_with(|| {
                let deps: HashMap<&str, &[String]> = tasks
                    .iter()
                    .filter_map(|t| {
                        t.definition
                            .as_ref()
                            .map(|d| (t.id.as_str(), d.depends_on.as_slice()))
                    })
                    .collect();
                let granted: HashSet<&str> = tasks
                    .iter()
                    .filter(|t| {
                        t.run.is_some_and(|r| r.status == RunStatus::Completed)
                            && t.definition.as_ref().is_some_and(|d| d.human_approval)
                    })
                    .map(|t| t.id.as_str())
                    .collect();
                gated_by(&deps, |id| granted.contains(id))
            });
            Settlement::Met {
                granted_approval_ancestor: gated.contains(task.id.as_str()),
            }
        } else if unreachable {
            Settlement::Unreachable
        } else {
            Settlement::Waiting
        };
        found.push((at, settlement));
    }
    found
}

#[cfg(test)]
mod tests {
    use super::*;

    fn task(id: &str, status: RunStatus, deps: &[&str]) -> RunTask {
        RunTask {
            id: id.into(),
            run: Some(RunState {
                status,
                why: Why::Other,
                undecided_failure: false,
            }),
            definition: Some(Definition {
                depends_on: deps.iter().map(|d| (*d).to_owned()).collect(),
                condition: Condition::Always,
                human_approval: false,
            }),
        }
    }

    #[test]
    fn a_task_whose_dependency_completed_is_met() {
        let tasks = [
            task("a", RunStatus::Completed, &[]),
            task("b", RunStatus::Blocked, &["a"]),
        ];
        assert_eq!(
            settle(&tasks),
            vec![(
                1,
                Settlement::Met {
                    granted_approval_ancestor: false
                }
            )]
        );
    }

    #[test]
    fn a_task_waits_while_its_dependency_has_not_settled_and_is_skipped_when_nothing_can_release_it(
    ) {
        let tasks = [
            task("a", RunStatus::Running, &[]),
            task("b", RunStatus::Blocked, &["a"]),
        ];
        assert_eq!(settle(&tasks), vec![(1, Settlement::Waiting)]);
        let tasks = [
            task("a", RunStatus::Cancelled, &[]),
            task("b", RunStatus::Blocked, &["a"]),
        ];
        assert_eq!(settle(&tasks), vec![(1, Settlement::Unreachable)]);
    }

    #[test]
    fn an_undecided_failure_still_counts_as_working() {
        let mut tasks = [
            task("a", RunStatus::Failed, &[]),
            task("h", RunStatus::Blocked, &[]),
        ];
        tasks[1].definition.as_mut().unwrap().condition = Condition::OnFailure("a".into());
        assert_eq!(
            settle(&tasks),
            vec![(
                1,
                Settlement::Met {
                    granted_approval_ancestor: false
                }
            )]
        );
        tasks[0].run.as_mut().unwrap().undecided_failure = true;
        assert_eq!(settle(&tasks), vec![(1, Settlement::Waiting)]);
    }
}
