//! The dependency half of `refreshReadiness` against Kotlin's `WorkflowRunFactory.settleInKotlin`
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it): 800 random runs (every status, every blocking code the loop reads, undecided
//! failures, tasks with a run and no definition or the reverse, missing dependencies and condition targets, approvals
//! upstream). Every blocked task must settle the way Kotlin's loop decides it.

use aive_core::workflow::graph::Condition;
use aive_core::workflow::readiness::{
    settle, Definition, RunState, RunStatus, RunTask, Settlement, Why,
};

fn status(name: &str) -> RunStatus {
    match name {
        "Created" => RunStatus::Created,
        "Blocked" => RunStatus::Blocked,
        "Ready" => RunStatus::Ready,
        "Planning" => RunStatus::Planning,
        "AwaitingApproval" => RunStatus::AwaitingApproval,
        "Running" => RunStatus::Running,
        "Verifying" => RunStatus::Verifying,
        "Retrying" => RunStatus::Retrying,
        "Completed" => RunStatus::Completed,
        "Failed" => RunStatus::Failed,
        "Escalated" => RunStatus::Escalated,
        "Cancelled" => RunStatus::Cancelled,
        other => panic!("bad status {other}"),
    }
}

/// The reduction of a `blockingReason.code` the Kotlin side applies.
fn why(code: &str) -> Why {
    match code {
        "EXECUTOR_INTEGRATION_UNAVAILABLE" | "ROLE_BUDGET_SPENT" | "SPEND_CAP_STOP" => Why::Held,
        "CONDITION_NOT_MET" => Why::ConditionNotMet,
        "APPROVAL_NOT_GRANTED" => Why::ApprovalNotGranted,
        "OPTIONAL_STEP_SKIPPED" => Why::OptionalSkipped,
        _ => Why::Other,
    }
}

fn task(line: &str) -> RunTask {
    let t: Vec<&str> = line.split(' ').collect();
    let run = (t[2] != "-").then(|| RunState {
        status: status(t[2]),
        why: why(t[3]),
        undecided_failure: t[4] == "1",
    });
    let definition = (t[5] == "1").then(|| Definition {
        depends_on: if t[6] == "-" {
            Vec::new()
        } else {
            t[6].split(',').map(str::to_owned).collect()
        },
        condition: match (t[7], t[8]) {
            ("always", _) => Condition::Always,
            ("any", x) if x != "-" => Condition::OnAnyOutcome(x.to_owned()),
            ("fail", x) if x != "-" => Condition::OnFailure(x.to_owned()),
            other => panic!("bad condition {other:?}"),
        },
        human_approval: t[9] == "1",
    });
    RunTask {
        id: t[1].to_owned(),
        run,
        definition,
    }
}

fn word(s: Settlement) -> &'static str {
    match s {
        Settlement::Waiting => "waiting",
        Settlement::Unreachable => "unreachable",
        Settlement::Met {
            granted_approval_ancestor: false,
        } => "met",
        Settlement::Met {
            granted_approval_ancestor: true,
        } => "metgranted",
    }
}

#[test]
fn every_blocked_task_settles_the_way_kotlin_decides() {
    let fixture = include_str!("data/jvm_readiness_fixture.txt");
    let mut cases = 0;
    let mut counts = std::collections::HashMap::<&str, usize>::new();
    let mut lines = fixture.lines().peekable();
    while let Some(head) = lines.next() {
        let n: usize = head
            .strip_prefix("C ")
            .expect("case header")
            .parse()
            .unwrap();
        let tasks: Vec<RunTask> = (0..n).map(|_| task(lines.next().unwrap())).collect();
        let mut want: Vec<(String, &str)> = Vec::new();
        while let Some(l) = lines.peek() {
            let Some(rest) = l.strip_prefix("S ") else {
                break;
            };
            let (id, answer) = rest.split_once(' ').unwrap();
            want.push((id.to_owned(), answer));
            lines.next();
        }
        let got: Vec<(String, &str)> = settle(&tasks)
            .into_iter()
            .map(|(at, s)| (tasks[at].id.clone(), word(s)))
            .collect();
        assert_eq!(got, want, "case {cases}: {tasks:#?}");
        for (_, answer) in &want {
            *counts.entry(answer).or_default() += 1;
        }
        cases += 1;
    }
    assert_eq!(cases, 800);
    for answer in ["waiting", "met", "metgranted", "unreachable"] {
        assert!(
            counts.get(answer).copied().unwrap_or(0) >= 20,
            "the fixture must cover {answer}: {counts:?}"
        );
    }
}
