//! The run loop's observable behaviour against Kotlin's, transcribed into Java (`scripts/gen-jvm-runloop-fixture.java`).
//! A script is a run (its tasks as flat facts), a list of steps (each a list of inputs) and, from the Java side, what every
//! step answers and what the run is afterwards; the Rust machine is fed the same script and must answer the same, step by
//! step, and snapshot the same. The line format is in the generator's header.

use aive_core::workflow::graph::Condition;
use aive_core::workflow::readiness::RunStatus;
use aive_core::workflow::run::{
    status_name, workflow_name, Entry, Input, RunError, RunMachine, Spec, StepOutput, Task,
};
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

fn workflow(name: &str) -> WorkflowStatus {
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

fn plain(text: &str) -> String {
    if text == "-" {
        String::new()
    } else {
        text.replace('_', " ")
    }
}

fn entry(text: &str) -> Entry {
    let f: Vec<&str> = text.split(':').collect();
    let id = f[0].to_owned();
    let condition = match f[5] {
        "A" => Condition::Always,
        c if c.starts_with("F=") => Condition::OnFailure(c[2..].to_owned()),
        c if c.starts_with("O=") => Condition::OnAnyOutcome(c[2..].to_owned()),
        other => panic!("bad condition {other}"),
    };
    Entry {
        task: Task {
            id: id.clone(),
            status: status(f[1]),
            attempt: f[2].parse().unwrap(),
            code: if f[3] == "-" {
                String::new()
            } else {
                f[3].to_owned()
            },
            message: plain(f[4]),
            undecided_failure: f[7].contains('U'),
        },
        spec: Spec {
            id,
            depends_on: if f[6] == "-" {
                Vec::new()
            } else {
                f[6].split('+').map(str::to_owned).collect()
            },
            condition,
            human_approval: f[7].contains('H'),
            release_check: f[7].contains('C'),
        },
    }
}

fn input(text: &str) -> Input {
    let f: Vec<&str> = text.split(':').collect();
    match f[0].chars().next().unwrap() {
        'T' if f.len() == 1 => Input::Tick {
            now: text[1..].parse().unwrap(),
        },
        'U' => Input::Undecided { task: f[1].into() },
        'D' => Input::Decided { task: f[1].into() },
        'S' => Input::Observed {
            task: f[1].into(),
            status: status(f[2]),
        },
        'R' => Input::Release { task: f[1].into() },
        'V' => Input::Veto {
            task: f[1].into(),
            code: f[2].into(),
            message: format!("veto {}", f[2]),
            cancel: f[3] == "cancel",
        },
        _ => panic!("bad input {text}"),
    }
}

fn join(items: Vec<String>) -> String {
    if items.is_empty() {
        "-".to_owned()
    } else {
        items.join(",")
    }
}

fn render(result: Result<StepOutput, RunError>) -> String {
    let out = match result {
        Ok(out) => out,
        Err(RunError::IllegalTransition { from, to }) => {
            return format!("ERR:{}>{}", status_name(from), status_name(to))
        }
        Err(RunError::UnknownTask(task)) => return format!("ERR:unknown:{task}"),
        Err(RunError::NotPending(task)) => return format!("ERR:notpending:{task}"),
    };
    let deltas = out
        .deltas
        .iter()
        .map(|d| {
            let mut parts = Vec::new();
            if let Some(s) = d.status {
                parts.push(format!("s={}", status_name(s)));
            }
            if let Some(c) = &d.code {
                parts.push(format!("c={}", if c.is_empty() { "-" } else { c }));
            }
            if let Some(m) = &d.message {
                parts.push(format!(
                    "m={}",
                    if m.is_empty() {
                        "-".to_owned()
                    } else {
                        m.replace(' ', "_")
                    }
                ));
            }
            format!("{}>{}", d.task, parts.join("+"))
        })
        .collect();
    let events = out
        .events
        .iter()
        .map(|e| format!("{}@{}", e.kind, e.task))
        .collect();
    let effects = out
        .effects
        .iter()
        .map(|e| format!("{}@{}#{}", e.kind, e.task, e.attempt))
        .collect();
    format!(
        "{};{};{};{};{}",
        out.run_status.map_or("-", workflow_name),
        join(deltas),
        join(events),
        join(effects),
        u8::from(out.persist)
    )
}

/// Runs one fixture line through the machine and compares every step's answer and the final snapshot with the line's.
fn check_line(line: &str) {
    let (left, want) = line.split_once(" = ").unwrap();
    let f: Vec<&str> = left.split(' ').collect();
    let entries: Vec<Entry> = f[2].split(';').map(entry).collect();
    let mut machine = RunMachine::open(workflow(f[1]), entries);
    let mut answers = Vec::new();
    for step in f[3].split('|') {
        let inputs: Vec<Input> = step.split(',').map(input).collect();
        answers.push(render(machine.step(&inputs)));
    }
    let (steps, snapshot) = want.split_once(" ## ").unwrap();
    assert_eq!(answers.join("|"), steps, "steps of {line}");
    assert_eq!(machine.snapshot(), snapshot, "snapshot of {line}");
}

fn check(mode: &str, expected_cases: usize) {
    let fixture = include_str!("data/jvm_runloop_fixture.txt");
    let mut cases = 0;
    for line in fixture
        .lines()
        .filter(|l| l.starts_with(&format!("{mode} ")))
    {
        check_line(line);
        cases += 1;
    }
    assert_eq!(cases, expected_cases, "{mode}");
}

#[test]
fn an_opened_and_ticked_run_answers_nothing_and_snapshots_as_kotlin_does() {
    check("open", 400);
}

#[test]
fn blocked_tasks_are_released_skipped_or_asked_about_as_kotlin_decides() {
    check("settle", 1500);
    let fixture = include_str!("data/jvm_runloop_fixture.txt");
    let settle: Vec<&str> = fixture
        .lines()
        .filter(|l| l.starts_with("settle "))
        .collect();
    let covered = |needle: &str| {
        settle
            .iter()
            .filter(|l| l.split_once(" = ").unwrap().1.contains(needle))
            .count()
    };
    for needle in [
        "s=Ready",
        "s=Cancelled",
        "c=CONDITION_NOT_MET",
        "CheckRelease@",
        "CheckReleaseGranted@",
        "ERR:notpending",
        "ERR:unknown",
        "Completed;",
        "Cancelled;",
        "AwaitingHuman;",
        "Failed;",
    ] {
        assert!(
            covered(needle) >= 10,
            "the settle cases must cover {needle}: {}",
            covered(needle)
        );
    }
}

/// Break tests: the harness must fail when the machine and the oracle differ, or it proves nothing.
fn first(mode: &str) -> &'static str {
    include_str!("data/jvm_runloop_fixture.txt")
        .lines()
        .find(|l| l.starts_with(&format!("{mode} ")))
        .unwrap()
}

#[test]
#[should_panic(expected = "snapshot of")]
fn a_corrupted_snapshot_is_caught() {
    let line = first("open");
    let (left, want) = line.split_once(" ## ").unwrap();
    check_line(&format!("{left} ## {}", want.replacen(":1:", ":9:", 1)));
}

#[test]
#[should_panic(expected = "steps of")]
fn a_corrupted_step_answer_is_caught() {
    let line = first("open");
    check_line(&line.replacen(" = ", " = X", 1));
}

#[test]
#[should_panic(expected = "steps of")]
fn a_corrupted_settle_answer_is_caught() {
    let line = first("settle");
    check_line(
        &line
            .replacen(";-;-;1", ";-;-;0", 1)
            .replacen("s=Ready", "s=Running", 1)
            .replacen(" = ", " = X", 1),
    );
}
