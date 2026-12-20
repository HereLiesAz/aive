//! `TaskRunTransitions` (`shared/.../workflow/TaskRunTransitions.kt`): which task status may follow which. A rule the
//! engine asks before every status change; Rust asks it inside the failure step ([`super::failure`]).

use super::readiness::RunStatus;
use RunStatus::{
    AwaitingApproval, Blocked, Cancelled, Completed, Created, Escalated, Failed, Planning, Ready,
    Retrying, Running, Verifying,
};

/// The statuses a task may move to from `from`, exactly Kotlin's table.
fn allowed(from: RunStatus) -> &'static [RunStatus] {
    match from {
        Created => &[Blocked, Ready, Cancelled],
        Blocked => &[Ready, Running, Verifying, Completed, Failed, Cancelled],
        Ready => &[
            Blocked,
            Planning,
            AwaitingApproval,
            Running,
            Verifying,
            Completed,
            Failed,
            Cancelled,
        ],
        Planning => &[Blocked, AwaitingApproval, Running, Failed, Cancelled],
        AwaitingApproval => &[Ready, Running, Failed, Retrying, Escalated, Cancelled],
        Running => &[
            Blocked,
            AwaitingApproval,
            Verifying,
            Completed,
            Failed,
            Retrying,
            Escalated,
            Cancelled,
        ],
        Verifying => &[Blocked, Completed, Retrying, Failed, Escalated, Cancelled],
        Retrying => &[
            Blocked,
            Planning,
            AwaitingApproval,
            Running,
            Verifying,
            Completed,
            Failed,
            Escalated,
            Cancelled,
        ],
        Completed | Cancelled => &[],
        Failed => &[Retrying, Escalated],
        Escalated => &[Retrying, Failed, Cancelled],
    }
}

/// `TaskRunTransitions.canTransition`.
pub fn can_transition(from: RunStatus, to: RunStatus) -> bool {
    allowed(from).contains(&to)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn finished_tasks_move_nowhere_and_a_failure_only_to_a_decision() {
        assert!(allowed(Completed).is_empty() && allowed(Cancelled).is_empty());
        assert!(can_transition(Failed, Retrying) && can_transition(Failed, Escalated));
        assert!(!can_transition(Failed, Running) && !can_transition(Running, Running));
        assert!(can_transition(Running, Retrying) && !can_transition(Blocked, Retrying));
    }
}
