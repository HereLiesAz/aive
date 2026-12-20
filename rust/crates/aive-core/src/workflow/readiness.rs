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
    /// `SPEND_CAP_STOP`. Only that breaker releases it.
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

/// One task run, with its definition if the workflow still has one.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RunTask {
    /// The task's id (the key of `WorkflowRun.taskRuns`).
    pub id: String,
    /// `TaskRun.status`.
    pub status: RunStatus,
    /// `TaskRun.blockingReason.code`, reduced.
    pub why: Why,
    /// In `undecidedFailures`: just marked Failed, failure policy not run yet, so for what waits on it it is still working.
    pub undecided_failure: bool,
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

/// The settlement of every blocked task that a dependency edge can still move, in `tasks` order. A task that is not
/// blocked, is held for another reason, or has no definition has no entry in the answer (Kotlin leaves it as it is).
pub fn settle(tasks: &[RunTask]) -> Vec<(usize, Settlement)> {
    // `undecidedFailures`: a Failed task still deciding counts as Running for what waits on it.
    let outcome = |t: &RunTask| {
        if t.undecided_failure && t.status == RunStatus::Failed {
            RunStatus::Running
        } else {
            t.status
        }
    };
    let by_id: HashMap<&str, &RunTask> = tasks.iter().map(|t| (t.id.as_str(), t)).collect();
    let skipped_optional =
        |t: &RunTask| outcome(t) == RunStatus::Failed && t.why == Why::OptionalSkipped;
    let skipped_branch = |t: &RunTask| {
        (outcome(t) == RunStatus::Cancelled && t.why == Why::ConditionNotMet) || skipped_optional(t)
    };
    let failure_outcome = |t: &RunTask| match outcome(t) {
        RunStatus::Failed | RunStatus::Escalated => true,
        RunStatus::Cancelled => !matches!(t.why, Why::ConditionNotMet | Why::ApprovalNotGranted),
        _ => false,
    };

    let mut found: Vec<(usize, Settlement)> = Vec::new();
    let mut gated: Option<HashSet<&str>> = None;
    for (at, task) in tasks.iter().enumerate() {
        if task.status != RunStatus::Blocked || task.why == Why::Held {
            continue;
        }
        let Some(definition) = &task.definition else {
            continue;
        };
        let dependencies: Vec<&RunTask> = definition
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
            // Only tasks with a definition count, and approvals are read from the run as it stands (not the
            // undecided-failure view), exactly as `hasGrantedApprovalAncestor` does.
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
                        t.status == RunStatus::Completed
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
