//! The rule behind `WorkflowEngine.handleFailure` (`shared/.../workflow`): what one task's failure does to
//! the run. See `docs/RUST-ENGINE-RUNLOOP.md`. Pure: the caller hands over the run's facts and gets back the decision,
//! the journal entries in order (kind and task only; Kotlin builds the `WorkflowEvent`s and the wording) and what changed
//! on the task, on the run, and on the tasks that waited on it. Kotlin applies the answer with `copy` and keeps every text.

use super::backoff::{retry_backoff_within, Backoff};
use super::downstream::{downstream_of, Node};
use super::readiness::RunStatus;
use super::run::{
    OUTPUT_CONTRACT_VIOLATION, RELAY_LEASE_LOST, STEP_ALLOWANCE_EXCEEDED, TASK_OUTPUT_REJECTED,
};
use super::status::WorkflowStatus;
use super::transitions::can_transition;
use std::collections::HashSet;

/// `RetryReason`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Reason {
    /// `ProviderFailure`.
    ProviderFailure,
    /// `PlanRejected`.
    PlanRejected,
    /// `VerificationFailed`.
    VerificationFailed,
    /// `TestsFailed`.
    TestsFailed,
    /// `IntegrationConflict`.
    IntegrationConflict,
}

/// A creature that took longer than allowed this many times goes to the keeper.
pub const MAX_TIMEOUTS: u32 = 2;

/// A task that has just failed, as far as [`route`] reads it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct JustFailed<'a> {
    /// `TaskDefinition.optional`.
    pub optional: bool,
    /// `TaskRun.timedOutAttempts`, this one included.
    pub timed_out_attempts: u32,
    /// `blockingReason.code`, empty for none.
    pub code: &'a str,
    /// Its status before it failed, when it had a run.
    pub was: Option<RunStatus>,
}

/// Where a failure goes.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Route {
    /// Slow twice: the keeper decides, whatever the step's escalation policy says.
    TimedOut,
    /// Its policy, with no retry and no other creature: it used its whole token allowance, which another attempt would spend
    /// again, or ran on another device and may already have had its side effects.
    NoSecondTry,
    /// Its policy, for a verification failure: the output was turned back for what it is, and the blocking message says what
    /// to fix.
    OutputRejected,
    /// Its policy, for this reason. A `ProviderFailure` may move to another provider first.
    Policy(Reason),
}

/// Which way a task that has just failed goes, before its policy is applied ([`handle_failure`]).
pub fn route(failed: &JustFailed) -> Route {
    // An optional creature is never a reason to ask the keeper: slow twice, it goes through its policy and is set aside.
    if !failed.optional && failed.timed_out_attempts >= MAX_TIMEOUTS {
        return Route::TimedOut;
    }
    match failed.code {
        STEP_ALLOWANCE_EXCEEDED | RELAY_LEASE_LOST => return Route::NoSecondTry,
        TASK_OUTPUT_REJECTED | OUTPUT_CONTRACT_VIOLATION => return Route::OutputRejected,
        _ => {}
    }
    Route::Policy(match failed.was {
        Some(RunStatus::Verifying) => Reason::VerificationFailed,
        Some(RunStatus::Planning) => Reason::PlanRejected,
        _ => Reason::ProviderFailure,
    })
}

/// `EscalationPolicy`.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Escalation {
    /// `FailWorkflow`.
    FailWorkflow,
    /// `RequireHumanDecision`.
    RequireHumanDecision,
    /// `Reassign(roleId)`.
    Reassign(String),
}

/// The task's retry and escalation policy, and whether it is optional.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Policy {
    /// `RetryPolicy.maxAttempts`.
    pub max_attempts: i32,
    /// `RetryPolicy.retryOn`.
    pub retry_on: Vec<Reason>,
    /// `RetryPolicy.includeFailureContext`.
    pub include_failure_context: bool,
    /// `TaskDefinition.escalationPolicy`.
    pub escalation: Escalation,
    /// `TaskDefinition.optional`.
    pub optional: bool,
}

/// The failing task's run, as far as the decision reads it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Failing {
    /// `TaskDefinition.id`.
    pub id: String,
    /// `TaskRun.id`, the seed of the retry's jitter.
    pub run_id: String,
    /// `TaskRun.status`.
    pub status: RunStatus,
    /// `TaskRun.attempt`.
    pub attempt: i32,
    /// `TaskRun.failedProviders.size`.
    pub failed_providers: i32,
    /// `TaskRun.heldAttempts`.
    pub held_attempts: i32,
}

/// One task, for the cancel of what waited on a failure: the run's tasks in the run's own order, then the definition's
/// tasks that have no run.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Waiter {
    /// `TaskDefinition.id`.
    pub id: String,
    /// `TaskDefinition.dependsOn`.
    pub depends_on: Vec<String>,
    /// `TaskRun.status`; none for a task of the definition that has no run (it still carries the chain, and is never cancelled).
    pub status: Option<RunStatus>,
    /// `TaskDefinition.condition is Always`; false for a task the definition does not have.
    pub condition_always: bool,
}

/// Everything one failure is decided from.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Input {
    /// The failing task and its run.
    pub task: Failing,
    /// Its policy.
    pub policy: Policy,
    /// Why it failed.
    pub reason: Reason,
    /// False when the caller says this failure is never retried.
    pub allow_retry: bool,
    /// False for a step stopped for its allowance: the keeper decides, another creature would spend it again.
    pub allow_reassign: bool,
    /// The clock.
    pub now_epoch_millis: i64,
    /// How long a retry after the provider's own trouble waits.
    pub waits: Backoff,
    /// Every task of the run in the run's order (the failing one included), then the definition's tasks with no run.
    pub tasks: Vec<Waiter>,
}

/// `FailureDecision`, after the optional-step and allowance rules.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Decision {
    /// `Retry(nextAttempt)`.
    Retry {
        /// The attempt that starts next.
        next_attempt: i32,
    },
    /// `RequireHumanDecision`.
    RequireHumanDecision,
    /// `Reassign(roleId)`.
    Reassign {
        /// The role that takes the task.
        role: String,
    },
    /// `FailWorkflow`: an optional task is skipped, any other ends the run.
    FailWorkflow,
}

/// One journal entry the failure appends; Kotlin builds the `WorkflowEvent`.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Event {
    /// `RetryScheduled` for the failing task.
    RetryScheduled {
        /// The attempt that starts next.
        next_attempt: i32,
        /// How long it waits.
        delay_millis: i64,
    },
    /// `HumanDecisionRequired` for the failing task.
    HumanDecisionRequired,
    /// `TaskEscalated` for the failing task, reassigned to `role` when there is one.
    TaskEscalated {
        /// The role it was reassigned to.
        role: Option<String>,
    },
    /// `TaskFailed` for the failing task.
    TaskFailed,
    /// `WorkflowFailed`.
    WorkflowFailed,
    /// `TaskCancelled` for a task that waited on the failure.
    TaskCancelled {
        /// The task.
        task: String,
    },
}

/// What the failure did.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Outcome {
    /// What was decided.
    pub decision: Decision,
    /// The journal entries, in order.
    pub events: Vec<Event>,
    /// The failing task's status afterwards.
    pub task_status: RunStatus,
    /// The failing task's attempt afterwards (a retry and a reassignment move it on).
    pub attempt: i32,
    /// `retryNotBefore` for a retry that waits.
    pub retry_not_before: Option<i64>,
    /// A turned-back output is told to the next attempt (`RetryPolicy.includeFailureContext`).
    pub keep_failure_context: bool,
    /// The run's status afterwards, or `None` when the run is left as it is (an optional task skipped).
    pub run_status: Option<WorkflowStatus>,
    /// The tasks that waited on the failure and are now Cancelled, in the run's order.
    pub cancelled: Vec<String>,
}

/// The step is refused: the status change the failure needs is not one the task may make (Kotlin's `Illegal task transition`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct IllegalTransition {
    /// Where the task is.
    pub from: RunStatus,
    /// Where the failure would have sent it.
    pub to: RunStatus,
}

/// The retry and escalation policy on the failing task, before the optional-step and allowance rules.
fn decide(task: &Failing, policy: &Policy, retry_on: &[Reason], reason: Reason) -> Decision {
    // A restart on another provider after that provider's own failure, and a restart after a spend limit stopped the task,
    // are not retries of the work.
    let used = task
        .attempt
        .wrapping_sub(task.failed_providers)
        .wrapping_sub(task.held_attempts)
        .max(1);
    if retry_on.contains(&reason) && used < policy.max_attempts {
        return Decision::Retry {
            next_attempt: task.attempt.wrapping_add(1),
        };
    }
    match &policy.escalation {
        Escalation::FailWorkflow => Decision::FailWorkflow,
        Escalation::RequireHumanDecision => Decision::RequireHumanDecision,
        // Reassignment is one more attempt past the retry budget, not an open-ended loop.
        Escalation::Reassign(role) if used <= policy.max_attempts => {
            Decision::Reassign { role: role.clone() }
        }
        Escalation::Reassign(_) => Decision::FailWorkflow,
    }
}

/// Decide and apply one task failure. `Err` is a status change the task may not make; nothing is changed then.
pub fn handle_failure(input: &Input) -> Result<Outcome, IllegalTransition> {
    let task = &input.task;
    let policy = &input.policy;
    let reason = input.reason;
    let retry_on: &[Reason] = if input.allow_retry {
        &policy.retry_on
    } else {
        &[]
    };
    let decided = decide(task, policy, retry_on, reason);
    // An optional creature is tried as often as its retry policy says, then skipped: never a reason to stop the run.
    // A step stopped for want of allowance is not given to another creature either: that would spend it again.
    let decision = match decided {
        Decision::Retry { .. } => decided,
        _ if policy.optional => Decision::FailWorkflow,
        Decision::Reassign { .. } if !input.allow_reassign => Decision::RequireHumanDecision,
        _ => decided,
    };
    let need = |to: RunStatus| {
        if can_transition(task.status, to) {
            Ok(())
        } else {
            Err(IllegalTransition {
                from: task.status,
                to,
            })
        }
    };
    let mut outcome = Outcome {
        decision: decision.clone(),
        events: Vec::new(),
        task_status: task.status,
        attempt: task.attempt,
        retry_not_before: None,
        keep_failure_context: false,
        run_status: None,
        cancelled: Vec::new(),
    };
    match decision {
        Decision::Retry { next_attempt } => {
            need(RunStatus::Retrying)?;
            let wait = if reason == Reason::ProviderFailure {
                retry_backoff_within(task.attempt, &task.run_id, input.waits)
            } else {
                0
            };
            outcome.events.push(Event::RetryScheduled {
                next_attempt,
                delay_millis: wait,
            });
            outcome.task_status = RunStatus::Retrying;
            outcome.attempt = next_attempt;
            outcome.keep_failure_context =
                reason == Reason::VerificationFailed && policy.include_failure_context;
            // Only the provider's own trouble waits; a rejected output or plan is retried at once.
            outcome.retry_not_before =
                (wait > 0).then(|| input.now_epoch_millis.wrapping_add(wait));
            outcome.run_status = Some(WorkflowStatus::Running);
        }
        Decision::RequireHumanDecision => {
            need(RunStatus::Escalated)?;
            outcome.events.push(Event::HumanDecisionRequired);
            outcome.events.push(Event::TaskEscalated { role: None });
            outcome.task_status = RunStatus::Escalated;
            outcome.run_status = Some(WorkflowStatus::AwaitingHuman);
        }
        Decision::Reassign { ref role } => {
            need(RunStatus::Retrying)?;
            outcome.events.push(Event::TaskEscalated {
                role: Some(role.clone()),
            });
            // A new attempt, counted against the policy, with fresh attempt-keyed gate ids.
            outcome.task_status = RunStatus::Retrying;
            outcome.attempt = task.attempt.wrapping_add(1);
            outcome.run_status = Some(WorkflowStatus::Running);
        }
        Decision::FailWorkflow => {
            if task.status != RunStatus::Failed {
                need(RunStatus::Failed)?;
            }
            outcome.events.push(Event::TaskFailed);
            outcome.task_status = RunStatus::Failed;
            if !policy.optional {
                outcome.events.push(Event::WorkflowFailed);
                outcome.run_status = Some(WorkflowStatus::Failed);
                // The run has ended: what waited on the failed task and had not started can never run. Failure handlers
                // and any-outcome tasks keep their own conditions and are left as they are.
                let nodes: Vec<Node> = input
                    .tasks
                    .iter()
                    .map(|t| Node {
                        id: t.id.clone(),
                        depends_on: t.depends_on.clone(),
                    })
                    .collect();
                let waiting: HashSet<String> =
                    downstream_of(&nodes, &task.id).into_iter().collect();
                for other in &input.tasks {
                    let never_started = matches!(
                        other.status,
                        Some(RunStatus::Blocked | RunStatus::Created | RunStatus::Ready)
                    );
                    if other.id != task.id
                        && waiting.contains(&other.id)
                        && never_started
                        && other.condition_always
                    {
                        outcome.events.push(Event::TaskCancelled {
                            task: other.id.clone(),
                        });
                        outcome.cancelled.push(other.id.clone());
                    }
                }
            }
        }
    }
    Ok(outcome)
}

#[cfg(test)]
mod tests {
    use super::super::backoff::retry_backoff_millis;
    use super::*;

    fn failed(code: &str) -> JustFailed<'_> {
        JustFailed {
            optional: false,
            timed_out_attempts: 0,
            code,
            was: Some(RunStatus::Running),
        }
    }

    #[test]
    fn the_status_before_a_failure_says_why_it_failed() {
        for (was, reason) in [
            (Some(RunStatus::Verifying), Reason::VerificationFailed),
            (Some(RunStatus::Planning), Reason::PlanRejected),
            (Some(RunStatus::Running), Reason::ProviderFailure),
            (Some(RunStatus::Ready), Reason::ProviderFailure),
            (None, Reason::ProviderFailure),
        ] {
            assert_eq!(
                route(&JustFailed { was, ..failed("") }),
                Route::Policy(reason)
            );
        }
    }

    #[test]
    fn a_code_that_says_what_happened_wins_over_the_status_before() {
        for code in [STEP_ALLOWANCE_EXCEEDED, RELAY_LEASE_LOST] {
            assert_eq!(route(&failed(code)), Route::NoSecondTry);
        }
        for code in [TASK_OUTPUT_REJECTED, OUTPUT_CONTRACT_VIOLATION] {
            let planning = JustFailed {
                was: Some(RunStatus::Planning),
                ..failed(code)
            };
            assert_eq!(route(&planning), Route::OutputRejected);
        }
    }

    #[test]
    fn slow_twice_goes_to_the_keeper_unless_the_step_is_optional() {
        let slow = |timed_out_attempts, optional| {
            route(&JustFailed {
                timed_out_attempts,
                optional,
                ..failed(STEP_ALLOWANCE_EXCEEDED)
            })
        };
        assert_eq!(slow(1, false), Route::NoSecondTry);
        assert_eq!(slow(2, false), Route::TimedOut);
        assert_eq!(slow(3, false), Route::TimedOut);
        assert_eq!(slow(3, true), Route::NoSecondTry);
    }

    fn policy(max: i32, escalation: Escalation) -> Policy {
        Policy {
            max_attempts: max,
            retry_on: vec![Reason::ProviderFailure, Reason::VerificationFailed],
            include_failure_context: true,
            escalation,
            optional: false,
        }
    }

    fn waiter(id: &str, deps: &[&str], status: RunStatus) -> Waiter {
        Waiter {
            id: id.into(),
            depends_on: deps.iter().map(|d| (*d).to_owned()).collect(),
            status: Some(status),
            condition_always: true,
        }
    }

    fn input(attempt: i32, policy: Policy, reason: Reason) -> Input {
        Input {
            task: Failing {
                id: "a".into(),
                run_id: "run-a".into(),
                status: RunStatus::Running,
                attempt,
                failed_providers: 0,
                held_attempts: 0,
            },
            policy,
            reason,
            allow_retry: true,
            allow_reassign: true,
            now_epoch_millis: 1_000,
            waits: Backoff::default(),
            tasks: vec![waiter("a", &[], RunStatus::Running)],
        }
    }

    #[test]
    fn a_provider_failure_retries_after_a_wait_and_a_turned_back_output_at_once() {
        let out = handle_failure(&input(
            1,
            policy(2, Escalation::FailWorkflow),
            Reason::ProviderFailure,
        ))
        .unwrap();
        assert_eq!(out.decision, Decision::Retry { next_attempt: 2 });
        let wait = retry_backoff_millis(1, "run-a");
        assert_eq!(out.retry_not_before, Some(1_000 + wait));
        assert_eq!(
            out.events,
            [Event::RetryScheduled {
                next_attempt: 2,
                delay_millis: wait
            }]
        );
        assert_eq!(
            (out.task_status, out.attempt, out.run_status),
            (RunStatus::Retrying, 2, Some(WorkflowStatus::Running))
        );
        assert!(!out.keep_failure_context);

        let out = handle_failure(&input(
            1,
            policy(2, Escalation::FailWorkflow),
            Reason::VerificationFailed,
        ))
        .unwrap();
        assert_eq!(out.retry_not_before, None);
        assert!(out.keep_failure_context);
    }

    #[test]
    fn past_the_retry_budget_the_escalation_policy_decides() {
        let mut fail = input(
            2,
            policy(2, Escalation::FailWorkflow),
            Reason::ProviderFailure,
        );
        fail.tasks = vec![
            waiter("a", &[], RunStatus::Running),
            waiter("b", &["a"], RunStatus::Blocked),
            waiter("c", &["b"], RunStatus::Ready),
            waiter("d", &["a"], RunStatus::Running),
            waiter("e", &["a"], RunStatus::Completed),
        ];
        let out = handle_failure(&fail).unwrap();
        assert_eq!(out.decision, Decision::FailWorkflow);
        assert_eq!(out.cancelled, ["b", "c"]);
        assert_eq!(out.run_status, Some(WorkflowStatus::Failed));
        assert_eq!(
            out.events,
            [
                Event::TaskFailed,
                Event::WorkflowFailed,
                Event::TaskCancelled { task: "b".into() },
                Event::TaskCancelled { task: "c".into() },
            ]
        );

        let human = handle_failure(&input(
            2,
            policy(2, Escalation::RequireHumanDecision),
            Reason::ProviderFailure,
        ))
        .unwrap();
        assert_eq!(human.run_status, Some(WorkflowStatus::AwaitingHuman));
        assert_eq!(
            human.events,
            [
                Event::HumanDecisionRequired,
                Event::TaskEscalated { role: None }
            ]
        );
    }

    #[test]
    fn a_reassignment_is_one_attempt_past_the_budget_and_never_for_a_stopped_allowance() {
        let reassign = Escalation::Reassign("r".into());
        let out = handle_failure(&input(
            2,
            policy(2, reassign.clone()),
            Reason::ProviderFailure,
        ))
        .unwrap();
        assert_eq!(out.decision, Decision::Reassign { role: "r".into() });
        assert_eq!((out.task_status, out.attempt), (RunStatus::Retrying, 3));
        // Once the reassigned attempt has failed too, the run fails.
        let out = handle_failure(&input(
            3,
            policy(2, reassign.clone()),
            Reason::ProviderFailure,
        ))
        .unwrap();
        assert_eq!(out.decision, Decision::FailWorkflow);
        let mut held = input(2, policy(2, reassign), Reason::ProviderFailure);
        held.allow_reassign = false;
        assert_eq!(
            handle_failure(&held).unwrap().decision,
            Decision::RequireHumanDecision
        );
    }

    #[test]
    fn spend_stops_and_failovers_are_not_retries_of_the_work() {
        let mut stopped = input(
            3,
            policy(2, Escalation::FailWorkflow),
            Reason::ProviderFailure,
        );
        stopped.task.failed_providers = 1;
        stopped.task.held_attempts = 1;
        assert_eq!(
            handle_failure(&stopped).unwrap().decision,
            Decision::Retry { next_attempt: 4 }
        );
        stopped.allow_retry = false;
        assert_eq!(
            handle_failure(&stopped).unwrap().decision,
            Decision::FailWorkflow
        );
    }

    #[test]
    fn an_optional_task_is_skipped_and_the_run_goes_on() {
        let mut optional = input(
            2,
            policy(2, Escalation::RequireHumanDecision),
            Reason::ProviderFailure,
        );
        optional.policy.optional = true;
        optional.tasks.push(waiter("b", &["a"], RunStatus::Blocked));
        let out = handle_failure(&optional).unwrap();
        assert_eq!(out.decision, Decision::FailWorkflow);
        assert_eq!(out.events, [Event::TaskFailed]);
        assert_eq!((out.run_status, out.cancelled.len()), (None, 0));
    }

    #[test]
    fn dependants_with_their_own_condition_or_already_started_are_left_alone() {
        let mut fail = input(2, policy(1, Escalation::FailWorkflow), Reason::TestsFailed);
        let mut handler = waiter("h", &["a"], RunStatus::Blocked);
        handler.condition_always = false;
        fail.tasks.extend([
            handler,
            waiter("p", &["a"], RunStatus::Planning),
            waiter("n", &["a"], RunStatus::Created),
        ]);
        assert_eq!(handle_failure(&fail).unwrap().cancelled, ["n"]);
    }

    #[test]
    fn a_task_with_no_run_still_carries_the_chain_but_is_never_cancelled() {
        let mut fail = input(2, policy(1, Escalation::FailWorkflow), Reason::TestsFailed);
        let mut middle = waiter("m", &["a"], RunStatus::Created);
        middle.status = None;
        fail.tasks
            .extend([middle, waiter("c", &["m"], RunStatus::Blocked)]);
        assert_eq!(handle_failure(&fail).unwrap().cancelled, ["c"]);
    }

    #[test]
    fn a_status_the_task_may_not_leave_for_is_refused() {
        let mut blocked = input(
            1,
            policy(2, Escalation::FailWorkflow),
            Reason::ProviderFailure,
        );
        blocked.task.status = RunStatus::Blocked;
        assert_eq!(
            handle_failure(&blocked),
            Err(IllegalTransition {
                from: RunStatus::Blocked,
                to: RunStatus::Retrying
            })
        );
        // A task that already failed stays so: Failed to Failed is not asked.
        let mut failed = input(
            2,
            policy(1, Escalation::FailWorkflow),
            Reason::ProviderFailure,
        );
        failed.task.status = RunStatus::Failed;
        assert!(handle_failure(&failed).is_ok());
    }
}
