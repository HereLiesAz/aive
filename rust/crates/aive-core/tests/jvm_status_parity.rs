//! `deriveWorkflowStatus` against Kotlin's `deriveWorkflowStatusInKotlin`
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it): 1,500 random
//! runs (every run and task status, optional creatures set aside, empty runs). Every case must derive Kotlin's status.

use aive_core::workflow::readiness::RunStatus;
use aive_core::workflow::status::{derive, TaskFact, WorkflowStatus};

fn task_status(name: &str) -> RunStatus {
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
        other => panic!("bad task status {other}"),
    }
}

fn run_status(name: &str) -> WorkflowStatus {
    match name {
        "Created" => WorkflowStatus::Created,
        "Running" => WorkflowStatus::Running,
        "AwaitingHuman" => WorkflowStatus::AwaitingHuman,
        "Completed" => WorkflowStatus::Completed,
        "Failed" => WorkflowStatus::Failed,
        "Cancelled" => WorkflowStatus::Cancelled,
        other => panic!("bad run status {other}"),
    }
}

#[test]
fn every_run_derives_the_status_kotlin_derives() {
    let fixture = include_str!("data/jvm_status_fixture.txt");
    let mut cases = 0;
    let mut seen = std::collections::HashSet::new();
    for line in fixture.lines() {
        let (input, want) = line.split_once(" = ").expect("case");
        let (run, tasks) = input.split_once(' ').expect("run and tasks");
        let tasks: Vec<TaskFact> = if tasks == "-" {
            Vec::new()
        } else {
            tasks
                .split(',')
                .map(|t| {
                    let (status, code) = t.split_once(':').expect("status:code");
                    TaskFact {
                        status: task_status(status),
                        optional_skipped: code == "OPTIONAL_STEP_SKIPPED",
                    }
                })
                .collect()
        };
        let got = derive(run_status(run), &tasks);
        assert_eq!(got, run_status(want), "case {cases}: {line}");
        seen.insert(want);
        cases += 1;
    }
    assert_eq!(cases, 1500);
    assert_eq!(
        seen.len(),
        5,
        "every derivable status must come up: {seen:?}"
    );
}
