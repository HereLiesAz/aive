//! The run loop's observable behaviour against the frozen reference Kotlin's loop left (its rules are Rust's alone now, so the
//! data is never regenerated).
//! A script is a run (its tasks as flat facts), a list of steps (each a list of inputs) and what every
//! step answers and what the run is afterwards; the Rust machine is fed the same script and must answer the same, step by
//! step, and snapshot the same. The line format is below. A line starting with `#` is a note
//! (`de-Java'd: was ...`, docs/RUST-DE-JAVA.md), not a case.
//!
//! ~~~text
//! A case is one line:
//! `<mode> <run status> <tasks> <steps> = <step results> ## <snapshot>`
//! <tasks> is `id:status:attempt:code:message:cond:deps:flags:role:tokens:held:allowance:artifacts:timedOut:exec(R|H|O):budgetRole:provider:providerRun:retryNotBefore:estimate:externalRun:timeLimit(O|A|M<n>):clock:progressAt:autoMillis:autoHard:awaits` joined (clock `attempt/started/auto/autoHard/waited/waitingSince|-1/lastSeen/progressAt/softAt|-1/activeEnd|-1`; flags also E effectful, N integration unavailable; exec also S system executor) (artifacts `id~key~notPassed` joined by `+`) by `;` (code and message `-` for none, `_` for spaces; cond `A`, `F=id` or `O=id`;
//! deps `a+b` or `-`; flags `-` or letters H human approval, C release check, U undecided failure), in run order.
//! <steps> is the inputs of each step joined by `,`, the steps joined by `|`:
//!   T<now> tick; U:<id> / D:<id> undecided failure marked / decided; R:<id> release; V:<id>:<code>:<keep|cancel> veto;
//!   O:<id>:<session status>:<Pass|Gate|Contract|Rejected>:<usage|->:<id~key joined by +|-> a session report; B:<role>:<budget|-> a role budget; X:<id>:<usage|-> what a stopped session spent;
//!   K:<id>:plan:<engine|own>, K:<id>:esc:<yes|no>, K:<id>:timeout, K:<id>:uncertain, K:<id>:human, K:-:cancel keeper commands (approve plan gate, resolve
//!   an escalation, escalate a timeout or an uncertain outcome, complete a human approval, cancel); an illegal change is `ERR:<from>><to>`, a finished run `ERR:finished`.
//!   Z:<paused 0|1>:<spendStopped 0|1> flags; P:<id>:<provider>:<estimate>:<plan|run> a Prepare answered; Q:<id>:<tokens|->:<plan|own> a draft finished; Y:<id>:<tokens|-> a draft failed;
//!   L:<id>:<provider>:<providerRun> a session started; F:<id> a start refused. A run field may carry `@max=<n>@lim=<provider~n+...>@paused@spend` after its status.
//!   A:<id>:<0|1> an integration became available or not; E:<id>:<status>:<run|-> an integration answered a dispatch or a poll.
//!   C:<id>:<progressAt|->:<autoMillis>:<autoHard>:<awaits 0|1> a creature's clock facts; G:<runCap|->:<hourCap|->:<runKnown>:<runUnpriced 0|1>:<hourKnown>:<hourUnpriced 0|1> the spend caps and spend (micro-dollars).
//!   K:-:pause:-, K:-:resume:-, K:-:lift:<id~status~code~message~retry01 joined by +|->, K:-:rewind:<id~status~code~message~role~stopped joined by +|-> the keeper's pause and resume, the lifting of
//!   a spend stop and a rewind (a lifecycle case may start with `@paused` and `@spend` after the run status); an unknown task is `ERR:unknown:<id>`.
//!   S:<id>:<status> a session observed in that status (a change the transition table forbids is ignored, as reconcile does).
//! An unknown id or an answer with no question pending is `ERR:unknown:<id>` or `ERR:notpending:<id>`.
//! A step result is `<run status|-> ; deltas ; events ; effects ; <persist 0|1>` or `ERR:<from>><to>`, steps joined by `|`.
//! A delta is `id>` and its changes joined by `+`: s=<status>, c=<code|->, m=<message>. An event is `kind@task`, an effect
//! `kind@task#attempt`; lists are joined by `,`, `-` for none. The snapshot is `run=<status>` then `id:status:attempt:code:message:undecided`
//! per task, sorted by id, a message with `_` for spaces.
//! ~~~

use aive_core::workflow::graph::Condition;
use aive_core::workflow::readiness::RunStatus;
use aive_core::workflow::run::{
    clock_text, status_name, workflow_name, Artifact, Caps, Clock, Command, Config, Effect, Entry,
    Event, Executor, Fresh, Input, Observation, Restore, RunError, RunMachine, SessionStatus, Spec,
    Spend, SpendCap, StepOutput, Task, TimeLimit, Verdict,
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
            role: if f[8] == "-" {
                String::new()
            } else {
                f[8].to_owned()
            },
            tokens: f[9].parse().unwrap(),
            held_attempts: f[10].parse().unwrap(),
            timed_out_attempts: f[13].parse().unwrap(),
            provider: if f[16] == "-" {
                String::new()
            } else {
                f[16].to_owned()
            },
            provider_run: if f[17] == "-" {
                String::new()
            } else {
                f[17].to_owned()
            },
            retry_not_before: (f[18] != "-").then(|| f[18].parse().unwrap()),
            estimate: f[19].parse().unwrap(),
            external_run: if f[20] == "-" {
                String::new()
            } else {
                f[20].to_owned()
            },
            unavailable: f[7].contains('N'),
            clock: (f[22] != "-").then(|| {
                let c: Vec<i64> = f[22].split('/').map(|n| n.parse().unwrap()).collect();
                let opt = |n: i64| (n >= 0).then_some(n);
                Clock {
                    attempt: c[0] as u32,
                    started_at: c[1],
                    auto_millis: c[2],
                    auto_hard_millis: c[3],
                    waited_millis: c[4],
                    waiting_since: opt(c[5]),
                    last_seen: c[6],
                    progress_at: c[7],
                    soft_at: opt(c[8]),
                    active_at_end: opt(c[9]),
                }
            }),
            progress_at: (f[23] != "-").then(|| f[23].parse().unwrap()),
            auto_millis: f[24].parse().unwrap(),
            auto_hard_millis: f[25].parse().unwrap(),
            awaits: f[26] == "1",
            artifacts: if f[12] == "-" {
                Vec::new()
            } else {
                f[12]
                    .split('+')
                    .map(|a| {
                        let p: Vec<&str> = a.split('~').collect();
                        Artifact {
                            id: p[0].to_owned(),
                            key: p[1].to_owned(),
                            not_passed: p[2] == "1",
                        }
                    })
                    .collect()
            },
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
            effectful: f[7].contains('E'),
            time_limit: match f[21] {
                "A" => TimeLimit::Auto,
                "O" => TimeLimit::Off,
                m => TimeLimit::Minutes(m[1..].parse().unwrap()),
            },
            executor: match f[14] {
                "R" => Executor::RoleAgent,
                "H" => Executor::HumanApproval,
                "S" => Executor::System,
                _ => Executor::Other,
            },
            budget_role: if f[15] == "-" {
                String::new()
            } else {
                f[15].to_owned()
            },
            allowance: if f[11] == "-" {
                None
            } else {
                Some(f[11].parse().unwrap())
            },
        },
    }
}

fn dash(text: &str) -> String {
    if text == "-" {
        String::new()
    } else {
        text.to_owned()
    }
}

fn parts(text: &str) -> impl Iterator<Item = &str> {
    text.split('+').filter(|p| *p != "-")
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
        'K' => Input::Keeper(match f[2] {
            "cancel" => Command::Cancel,
            "plan" => Command::ApprovePlanGate {
                task: f[1].into(),
                engine_plan_gate: f[3] == "engine",
            },
            "esc" => Command::ResolveEscalation {
                task: f[1].into(),
                approved: f[3] == "yes",
            },
            "timeout" => Command::EscalateTimedOut {
                task: f[1].into(),
                reason: "slow".into(),
            },
            "uncertain" => Command::EscalateOutcomeUncertain {
                task: f[1].into(),
                reason: "uncertain outcome".into(),
            },
            "human" => Command::CompleteHumanApproval { task: f[1].into() },
            "pause" => Command::Pause,
            "resume" => Command::Resume,
            "lift" => Command::LiftSpend {
                restores: parts(f[3])
                    .map(|p| {
                        let r: Vec<&str> = p.split('~').collect();
                        Restore {
                            task: r[0].into(),
                            status: status(r[1]),
                            code: dash(r[2]),
                            message: dash(r[3]).replace('_', " "),
                            resume_as_retry: r[4] == "1",
                        }
                    })
                    .collect(),
            },
            "rewind" => Command::Rewind {
                fresh: parts(f[3])
                    .map(|p| {
                        let r: Vec<&str> = p.split('~').collect();
                        Fresh {
                            task: r[0].into(),
                            status: status(r[1]),
                            code: dash(r[2]),
                            message: dash(r[3]).replace('_', " "),
                            role: dash(r[4]),
                            stopped_tokens: r[5].parse().unwrap(),
                        }
                    })
                    .collect(),
            },
            other => panic!("bad command {other}"),
        }),
        'C' => Input::Clock {
            task: f[1].into(),
            progress_at: (f[2] != "-").then(|| f[2].parse().unwrap()),
            auto_millis: f[3].parse().unwrap(),
            auto_hard_millis: f[4].parse().unwrap(),
            awaits: f[5] == "1",
        },
        'G' => Input::Spending {
            caps: Caps {
                run_cost_micros: (f[1] != "-").then(|| f[1].parse().unwrap()),
                hourly_micros: (f[2] != "-").then(|| f[2].parse().unwrap()),
            },
            spend: Spend {
                run_known_micros: f[3].parse().unwrap(),
                run_unpriced: f[4] == "1",
                hourly_known_micros: f[5].parse().unwrap(),
                hourly_unpriced: f[6] == "1",
            },
        },
        'A' => Input::Availability {
            task: f[1].into(),
            available: f[2] == "1",
        },
        'E' => Input::ExecutorObserved {
            task: f[1].into(),
            status: status(f[2]),
            external_run: (f[3] != "-").then(|| f[3].to_owned()),
        },
        'Z' => Input::Flags {
            paused: f[1] == "1",
            spend_stopped: f[2] == "1",
        },
        'P' => Input::Prepared {
            task: f[1].into(),
            provider: f[2].into(),
            estimate: f[3].parse().unwrap(),
            plan_gate: f[4] == "plan",
        },
        'Q' => Input::Drafted {
            task: f[1].into(),
            tokens: (f[2] != "-").then(|| f[2].parse().unwrap()),
            plan: f[3] == "plan",
        },
        'Y' => Input::DraftFailed {
            task: f[1].into(),
            tokens: (f[2] != "-").then(|| f[2].parse().unwrap()),
        },
        'L' => Input::Started {
            task: f[1].into(),
            provider: f[2].into(),
            provider_run: f[3].into(),
        },
        'F' => Input::Refused { task: f[1].into() },
        'B' => Input::RoleBudget {
            role: f[1].into(),
            budget: (f[2] != "-").then(|| f[2].parse().unwrap()),
        },
        'X' => Input::Stopped {
            task: f[1].into(),
            tokens: (f[2] != "-").then(|| f[2].parse().unwrap()),
            refusal: None,
        },
        'O' => Input::Reconcile(Observation {
            task: f[1].into(),
            status: match f[2] {
                "Planning" => SessionStatus::Planning,
                "AwaitingApproval" => SessionStatus::AwaitingApproval,
                "Running" => SessionStatus::Running,
                "Completed" => SessionStatus::Completed,
                "Failed" => SessionStatus::Failed,
                "Unknown" => SessionStatus::Unknown,
                other => panic!("bad session status {other}"),
            },
            verdict: match f[3] {
                "Pass" => Verdict::Pass,
                "Gate" => Verdict::GateTurnedBack,
                "Contract" => Verdict::ContractViolated,
                "Rejected" => Verdict::Rejected,
                other => panic!("bad verdict {other}"),
            },
            message: format!("verdict {}", f[3]),
            usage: (f[4] != "-").then(|| f[4].parse().unwrap()),
            artifacts: if f[5] == "-" {
                Vec::new()
            } else {
                f[5].split('+')
                    .map(|a| {
                        let (id, key) = a.split_once('~').unwrap();
                        Artifact {
                            id: id.to_owned(),
                            key: key.to_owned(),
                            not_passed: false,
                        }
                    })
                    .collect()
            },
        }),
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

/// A journal entry as the fixture writes it: `<kind>@<task>`, the task empty for the run.
fn event(event: &Event) -> String {
    let (kind, task) = match event {
        Event::WorkflowCompleted => ("WorkflowCompleted", ""),
        Event::WorkflowCancelled => ("WorkflowCancelled", ""),
        Event::WorkflowFailed => ("WorkflowFailed", ""),
        Event::TaskCompleted { task } => ("TaskCompleted", task.as_str()),
        Event::TaskCancelled { task } => ("TaskCancelled", task.as_str()),
        Event::TaskFailed { task } => ("TaskFailed", task.as_str()),
        Event::HumanDecisionRequired { task, .. } => ("HumanDecisionRequired", task.as_str()),
        Event::TaskEscalated { task, .. } => ("TaskEscalated", task.as_str()),
        Event::AgentAssigned { task, .. } => ("AgentAssigned", task.as_str()),
        Event::ExecutorAssigned { task } => ("ExecutorAssigned", task.as_str()),
        Event::TaskStarted { task, .. } => ("TaskStarted", task.as_str()),
        Event::ProviderUsageRecorded { task, .. } => ("ProviderUsageRecorded", task.as_str()),
        Event::VerificationFailed { task, .. } => ("VerificationFailed", task.as_str()),
        Event::ArtifactCreated { task, .. } => ("ArtifactCreated", task.as_str()),
        Event::ExternalRunCancelFailed { task, .. } => ("ExternalRunCancelFailed", task.as_str()),
    };
    format!("{kind}@{task}")
}

/// An effect as the fixture writes it: `<kind>@<task>#<attempt>`, the task empty and the attempt 0 for a spend stop.
fn effect(effect: &Effect) -> String {
    let (kind, task, attempt) = match effect {
        Effect::Prepare { task, attempt } => ("Prepare", task.as_str(), *attempt),
        Effect::DraftPlan { task, attempt, .. } => ("DraftPlan", task.as_str(), *attempt),
        Effect::StartSession { task, attempt, .. } => ("StartSession", task.as_str(), *attempt),
        Effect::CancelSession { task, attempt, .. } => ("CancelSession", task.as_str(), *attempt),
        Effect::CheckRelease {
            task,
            attempt,
            granted: true,
        } => ("CheckReleaseGranted", task.as_str(), *attempt),
        Effect::CheckRelease {
            task,
            attempt,
            granted: false,
        } => ("CheckRelease", task.as_str(), *attempt),
        Effect::DispatchExecutor { task, attempt } => ("DispatchExecutor", task.as_str(), *attempt),
        Effect::PollExecutor { task, attempt } => ("PollExecutor", task.as_str(), *attempt),
        Effect::NoteSoftDeadline { task, attempt } => ("NoteSoftDeadline", task.as_str(), *attempt),
        Effect::EnsureGate { task, attempt } => ("EnsureGate", task.as_str(), *attempt),
        Effect::SpendStop(SpendCap::RunCost) => ("SpendStopRunCost", "", 0),
        Effect::SpendStop(SpendCap::RunCostUnknown) => ("SpendStopRunCostUnknown", "", 0),
        Effect::SpendStop(SpendCap::Hourly) => ("SpendStopHourly", "", 0),
    };
    format!("{kind}@{task}#{attempt}")
}

fn render(result: Result<StepOutput, RunError>) -> String {
    let out = match result {
        Ok(out) => out,
        Err(RunError::IllegalTransition { from, to }) => {
            return format!("ERR:{}>{}", status_name(from), status_name(to))
        }
        Err(RunError::UnknownTask(task)) => return format!("ERR:unknown:{task}"),
        Err(RunError::NotPending(task)) => return format!("ERR:notpending:{task}"),
        Err(RunError::RunFinished) => return "ERR:finished".to_owned(),
        Err(RunError::NotHumanApproval(task)) => return format!("ERR:nothuman:{task}"),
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
            if let Some(a) = d.attempt {
                parts.push(format!("a={a}"));
            }
            if let Some(t) = d.timed_out_attempts {
                parts.push(format!("t={t}"));
            }
            if let Some(h) = d.held_attempts {
                parts.push(format!("h={h}"));
            }
            if let Some(c) = &d.clock {
                parts.push(format!("w={}", clock_text(*c)));
            }
            if let Some(k) = d.tokens {
                parts.push(format!("k={k}"));
            }
            if let Some(e) = &d.external_run {
                parts.push(format!("e={}", if e.is_empty() { "-" } else { e }));
            }
            if let Some(p) = &d.provider {
                parts.push(format!("p={}", if p.is_empty() { "-" } else { p }));
            }
            if let Some(r) = &d.provider_run {
                parts.push(format!("r={}", if r.is_empty() { "-" } else { r }));
            }
            if let Some(f) = &d.artifact_ids {
                parts.push(format!(
                    "f={}",
                    if f.is_empty() {
                        "-".to_owned()
                    } else {
                        f.join("+")
                    }
                ));
            }
            format!("{}>{}", d.task, parts.join("+"))
        })
        .collect();
    let events = out.events.iter().map(event).collect();
    let effects = out.effects.iter().map(effect).collect();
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
    let mut head = f[1].split('@');
    let run = head.next().unwrap();
    let mut config = Config::default();
    for part in head {
        match part.split_once('=') {
            Some(("max", n)) => config.max_concurrent = n.parse().unwrap(),
            Some(("lim", l)) => {
                for pair in l.split('+') {
                    let (p, n) = pair.split_once('~').unwrap();
                    config
                        .provider_limits
                        .insert(p.to_owned(), n.parse().unwrap());
                }
            }
            None if part == "paused" => config.paused = true,
            None if part == "spend" => config.spend_stopped = true,
            _ => panic!("bad run option {part}"),
        }
    }
    let mut machine = RunMachine::open_with(workflow(run), entries, config);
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

#[test]
fn sessions_reconcile_and_budgets_and_allowances_stop_work_as_kotlin_does() {
    check("reconcile", 2500);
    let fixture = include_str!("data/jvm_runloop_fixture.txt");
    let rich: Vec<&str> = fixture
        .lines()
        .filter(|l| l.starts_with("reconcile "))
        .collect();
    let covered = |needle: &str| {
        rich.iter()
            .filter(|l| l.split_once(" = ").unwrap().1.contains(needle))
            .count()
    };
    for needle in [
        "TaskCompleted@",
        "ArtifactCreated@",
        "ProviderUsageRecorded@",
        "VerificationFailed@",
        "WorkflowCompleted@",
        "WorkflowCancelled@",
        "CancelSession@",
        "c=ROLE_BUDGET_SPENT",
        "c=STEP_ALLOWANCE_EXCEEDED",
        "c=gate-verdict-blocked",
        "c=OUTPUT_CONTRACT_VIOLATION",
        "c=TASK_OUTPUT_REJECTED",
        "h=",
    ] {
        assert!(
            covered(needle) >= 3,
            "the reconcile cases must cover {needle}: {}",
            covered(needle)
        );
    }
}

#[test]
fn keeper_commands_and_gate_decisions_change_a_run_as_the_engine_does() {
    check("keeper", 3000);
    let fixture = include_str!("data/jvm_runloop_fixture.txt");
    let rows: Vec<&str> = fixture
        .lines()
        .filter(|l| l.starts_with("keeper "))
        .collect();
    let covered = |needle: &str| {
        rows.iter()
            .filter(|l| l.split_once(" = ").unwrap().1.contains(needle))
            .count()
    };
    for needle in [
        "TaskFailed@",
        "WorkflowFailed@",
        "HumanDecisionRequired@",
        "TaskEscalated@",
        "TaskCompleted@",
        "TaskCancelled@",
        "WorkflowCancelled@",
        "c=OUTCOME_UNCERTAIN",
        "ERR:finished",
        "ERR:nothuman",
        "ERR:Running>Ready",
        "t=0",
        "s=Retrying",
        "s=Escalated",
    ] {
        assert!(
            covered(needle) >= 3,
            "the keeper cases must cover {needle}: {}",
            covered(needle)
        );
    }
}

#[test]
fn pause_resume_a_lifted_spend_stop_and_a_rewind_change_a_run_as_the_engine_does() {
    check("lifecycle", 3000);
    let fixture = include_str!("data/jvm_runloop_fixture.txt");
    let rows: Vec<&str> = fixture
        .lines()
        .filter(|l| l.starts_with("lifecycle "))
        .collect();
    let covered = |needle: &str| {
        rows.iter()
            .filter(|l| l.split_once(" = ").unwrap().1.contains(needle))
            .count()
    };
    for needle in [
        "s=Retrying",
        "s=Ready",
        "a=",
        "ERR:unknown",
        "ERR:finished",
        "Completed;",
        "AwaitingHuman;",
    ] {
        assert!(
            covered(needle) >= 3,
            "the lifecycle cases must cover {needle}: {}",
            covered(needle)
        );
    }
    assert!(rows
        .iter()
        .any(|l| l.split(' ').nth(1).unwrap().contains("@spend")));
    assert!(rows.iter().any(|l| l.contains("K:-:rewind:t")));
    assert!(rows.iter().any(|l| l.contains("K:-:lift:t")));
}

#[test]
fn ready_tasks_are_dispatched_within_slots_limits_and_budgets_as_kotlin_does() {
    check("dispatch", 3000);
    let fixture = include_str!("data/jvm_runloop_fixture.txt");
    let rows: Vec<&str> = fixture
        .lines()
        .filter(|l| l.starts_with("dispatch "))
        .collect();
    let covered = |needle: &str| {
        rows.iter()
            .filter(|l| l.split_once(" = ").unwrap().1.contains(needle))
            .count()
    };
    for needle in [
        "Prepare@",
        "StartSession@",
        "DraftPlan@",
        "AgentAssigned@",
        "TaskStarted@",
        "HumanDecisionRequired@",
        "s=AwaitingApproval",
        "s=Running",
        "c=ROLE_BUDGET_SPENT",
        "s=Failed",
        "ERR:notpending",
        "p=p",
    ] {
        assert!(
            covered(needle) >= 20,
            "the dispatch cases must cover {needle}: {}",
            covered(needle)
        );
    }
}

#[test]
fn system_executors_are_dispatched_polled_blocked_and_recovered_as_kotlin_does() {
    check("system", 3000);
    let fixture = include_str!("data/jvm_runloop_fixture.txt");
    let rows: Vec<&str> = fixture
        .lines()
        .filter(|l| l.starts_with("system "))
        .collect();
    let covered = |needle: &str| {
        rows.iter()
            .filter(|l| l.split_once(" = ").unwrap().1.contains(needle))
            .count()
    };
    for needle in [
        "DispatchExecutor@",
        "PollExecutor@",
        "EnsureGate@",
        "c=EXECUTOR_INTEGRATION_UNAVAILABLE",
        "c=OUTCOME_UNCERTAIN",
        "e=x",
        "s=Completed",
        "s=Failed",
        "TaskCompleted@",
        "ERR:notpending",
    ] {
        assert!(
            covered(needle) >= 20,
            "the system cases must cover {needle}: {}",
            covered(needle)
        );
    }
}

#[test]
fn clocks_deadlines_and_spend_caps_stop_work_as_kotlin_does() {
    check("clock", 3000);
    let fixture = include_str!("data/jvm_runloop_fixture.txt");
    let rows: Vec<&str> = fixture
        .lines()
        .filter(|l| l.starts_with("clock "))
        .collect();
    let covered = |needle: &str| {
        rows.iter()
            .filter(|l| l.split_once(" = ").unwrap().1.contains(needle))
            .count()
    };
    for needle in [
        "NoteSoftDeadline@",
        "CancelSession@",
        "t=",
        "w=",
        "SpendStopRunCost@",
        "SpendStopHourly@",
        "SpendStopRunCostUnknown@",
        "s=Failed",
    ] {
        assert!(
            covered(needle) >= 20,
            "the clock cases must cover {needle}: {}",
            covered(needle)
        );
    }
}

/// Criterion (g) of docs/RUST-ENGINE-RUNLOOP.md: a step is a function of the machine's state and its inputs. Every step of every
/// fixture script is taken twice, once on a clone of the machine, and must answer and leave the same.
#[test]
fn a_recorded_input_stream_replays_to_identical_outputs() {
    let fixture = include_str!("data/jvm_runloop_fixture.txt");
    let mut steps = 0;
    for line in fixture.lines().filter(|l| !l.starts_with('#')) {
        let (left, _) = line.split_once(" = ").unwrap();
        let f: Vec<&str> = left.split(' ').collect();
        let entries: Vec<Entry> = f[2].split(';').map(entry).collect();
        let mut head = f[1].split('@');
        let run = head.next().unwrap();
        let mut config = Config::default();
        for part in head {
            match part.split_once('=') {
                Some(("max", n)) => config.max_concurrent = n.parse().unwrap(),
                Some(("lim", l)) => {
                    for pair in l.split('+') {
                        let (p, n) = pair.split_once('~').unwrap();
                        config
                            .provider_limits
                            .insert(p.to_owned(), n.parse().unwrap());
                    }
                }
                None if part == "paused" => config.paused = true,
                None if part == "spend" => config.spend_stopped = true,
                _ => panic!("bad run option {part}"),
            }
        }
        let mut machine = RunMachine::open_with(workflow(run), entries, config);
        for step in f[3].split('|') {
            let inputs: Vec<Input> = step.split(',').map(input).collect();
            let mut twin = machine.clone();
            let first = render(machine.step(&inputs));
            let second = render(twin.step(&inputs));
            assert_eq!(first, second, "replay differs on {line}");
            assert_eq!(
                machine.snapshot(),
                twin.snapshot(),
                "replayed state differs on {line}"
            );
            steps += 1;
        }
    }
    assert!(steps > 40_000, "only {steps} steps were replayed");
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
