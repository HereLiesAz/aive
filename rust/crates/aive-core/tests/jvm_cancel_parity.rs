//! `cancelledRunView` against Kotlin's `cancelledRunViewInKotlin`
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it): 1,200 random runs
//! (every run and task status, empty runs). Every case must cancel exactly the tasks Kotlin cancels, or leave an ended run alone.

use aive_core::workflow::cancel::cancelled_flags;
use aive_core::workflow::readiness::RunStatus;
use aive_core::workflow::status::WorkflowStatus;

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
fn every_run_is_cancelled_the_way_kotlin_cancels_it() {
    let fixture = include_str!("data/jvm_cancel_fixture.txt");
    let (mut cases, mut left_alone, mut changed) = (0, 0, 0);
    for line in fixture.lines() {
        let (input, want) = line.split_once(" = ").expect("case");
        let (run, tasks) = input.split_once(' ').expect("run and tasks");
        let before: Vec<&str> = if tasks == "-" {
            Vec::new()
        } else {
            tasks.split(',').collect()
        };
        let statuses: Vec<RunStatus> = before.iter().map(|s| task_status(s)).collect();
        let got = cancelled_flags(run_status(run), &statuses);
        if want == "same" {
            assert_eq!(got, None, "case {cases}: {line}");
            left_alone += 1;
            cases += 1;
            continue;
        }
        let after: Vec<&str> = if want == "-" {
            Vec::new()
        } else {
            want.split(',').collect()
        };
        let flags = got.unwrap_or_else(|| panic!("case {cases}: {line}: left alone"));
        let rebuilt: Vec<&str> = before
            .iter()
            .zip(&flags)
            .map(|(was, cancelled)| if *cancelled { "Cancelled" } else { *was })
            .collect();
        assert_eq!(rebuilt, after, "case {cases}: {line}");
        changed += flags.iter().filter(|c| **c).count();
        cases += 1;
    }
    assert_eq!(cases, 1200);
    assert!(
        left_alone >= 300 && changed >= 500,
        "left alone {left_alone}, cancelled {changed}"
    );
}
