//! `handleFailure` against Kotlin's `failureStepInKotlin`
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it): 3,000 random failures
//! (every reason and task status, every escalation policy, optional tasks, spend and failover counters, random graphs
//! with dependants in every state). Every case must decide, journal, change and refuse exactly as Kotlin does.

use aive_core::workflow::failure::{
    handle_failure, Decision, Escalation, Event, Failing, Input, Policy, Reason, Waiter,
};
use aive_core::workflow::readiness::RunStatus;
use aive_core::workflow::status::WorkflowStatus;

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
        other => panic!("bad task status {other}"),
    }
}

fn name(status: RunStatus) -> &'static str {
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

fn reason(name: &str) -> Reason {
    match name {
        "ProviderFailure" => Reason::ProviderFailure,
        "PlanRejected" => Reason::PlanRejected,
        "VerificationFailed" => Reason::VerificationFailed,
        "TestsFailed" => Reason::TestsFailed,
        "IntegrationConflict" => Reason::IntegrationConflict,
        other => panic!("bad reason {other}"),
    }
}

fn parse(line: &str) -> Input {
    let f: Vec<&str> = line.split(' ').collect();
    let (max, include) = match f[2].strip_suffix("+ctx") {
        Some(max) => (max, true),
        None => (f[2], false),
    };
    let tasks: Vec<Waiter> = f[12]
        .split(',')
        .map(|t| {
            let p: Vec<&str> = t.split(':').collect();
            Waiter {
                id: p[0].into(),
                status: Some(status(p[1])),
                condition_always: p[2] == "1",
                depends_on: if p[3] == "-" {
                    Vec::new()
                } else {
                    p[3].split('+').map(str::to_owned).collect()
                },
            }
        })
        .collect();
    Input {
        task: Failing {
            id: tasks[0].id.clone(),
            run_id: f[11].into(),
            status: tasks[0].status.unwrap(),
            attempt: f[7].parse().unwrap(),
            failed_providers: f[8].parse().unwrap(),
            held_attempts: f[9].parse().unwrap(),
        },
        policy: Policy {
            max_attempts: max.parse().unwrap(),
            retry_on: if f[1] == "-" {
                Vec::new()
            } else {
                f[1].split(',').map(reason).collect()
            },
            include_failure_context: include,
            escalation: match f[3] {
                "F" => Escalation::FailWorkflow,
                "H" => Escalation::RequireHumanDecision,
                other => Escalation::Reassign(other.strip_prefix("R:").unwrap().into()),
            },
            optional: f[4] == "1",
        },
        reason: reason(f[0]),
        allow_retry: f[5] == "1",
        allow_reassign: f[6] == "1",
        now_epoch_millis: f[10].parse().unwrap(),
        tasks,
    }
}

fn render(input: &Input) -> String {
    let out = match handle_failure(input) {
        Ok(out) => out,
        Err(refused) => return format!("ERR {}>{}", name(refused.from), name(refused.to)),
    };
    let decision = match &out.decision {
        Decision::Retry { .. } => "Retry".to_owned(),
        Decision::RequireHumanDecision => "Human".to_owned(),
        Decision::Reassign { role } => format!("Reassign:{role}"),
        Decision::FailWorkflow => "Fail".to_owned(),
    };
    let events: Vec<String> = out
        .events
        .iter()
        .map(|e| match e {
            Event::RetryScheduled {
                next_attempt,
                delay_millis,
            } => format!("R{next_attempt}@{delay_millis}"),
            Event::HumanDecisionRequired => "H".into(),
            Event::TaskEscalated { role: None } => "E".into(),
            Event::TaskEscalated { role: Some(r) } => format!("E:{r}"),
            Event::TaskFailed => "F".into(),
            Event::WorkflowFailed => "W".into(),
            Event::TaskCancelled { task } => format!("C:{task}"),
        })
        .collect();
    let run = match out.run_status {
        None => "-",
        Some(WorkflowStatus::Running) => "Running",
        Some(WorkflowStatus::AwaitingHuman) => "AwaitingHuman",
        Some(WorkflowStatus::Failed) => "Failed",
        Some(other) => panic!("unexpected run status {other:?}"),
    };
    format!(
        "{decision};{};{};{};{};{};{run};{}",
        events.join(","),
        name(out.task_status),
        out.attempt,
        out.retry_not_before
            .map_or("-".to_owned(), |t| t.to_string()),
        u8::from(out.keep_failure_context),
        if out.cancelled.is_empty() {
            "-".to_owned()
        } else {
            out.cancelled.join(",")
        },
    )
}

#[test]
fn every_failure_is_handled_the_way_kotlin_handles_it() {
    let fixture = include_str!("data/jvm_failure_fixture.txt");
    let (mut cases, mut refused, mut cancelling, mut waiting) = (0, 0, 0, 0);
    for line in fixture.lines() {
        let (input, want) = line.split_once(" = ").expect("case");
        assert_eq!(render(&parse(input)), want, "case {cases}: {line}");
        refused += usize::from(want.starts_with("ERR"));
        cancelling += usize::from(want.contains(";C:") || want.contains(",C:"));
        waiting += usize::from(!want.contains("@0;") && want.contains(";R"));
        cases += 1;
    }
    assert_eq!(cases, 3000);
    assert!(
        refused > 200 && cancelling > 100 && waiting > 100,
        "refused {refused}, cancelling {cancelling}, waiting {waiting}"
    );
}
