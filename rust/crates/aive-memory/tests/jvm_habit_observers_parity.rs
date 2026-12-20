//! Parity of the workflow habit observers with the Kotlin code, on scenarios the JVM ran.
//!
//! `tests/data/jvm_habit_observers_fixture.txt` is made by `scripts/gen-jvm-habit-observers-fixture.java`: the
//! Kotlin `ProcedureVerifications`, `ProcedureVerificationObserver`, `HabitDecisionObserver`,
//! `HabitFlagObserver` and `HabitReplayObserver` (with the dependency, taint and verdict rules they read)
//! transcribed into Java and run over random runs. A case is the scenario (lines `P R D T U A L K`) then the
//! effects the observers made (`X <observer> <round> <hex>`), each observer run twice over the unchanged run.
//! The Rust observers must make the same effects in the same order.

use aive_core::workflow::readiness::RunStatus;
use aive_memory::habits::observers::model::*;
use aive_memory::habits::observers::*;
use aive_memory::habits::redactor::TaskExecutor;
use aive_memory::habits::replay::ReplaySourceRun;
use aive_memory::habits::trace::{ProcedureTrace, ProcedureTraceVerification};
use std::collections::{BTreeMap, BTreeSet, HashMap};

const FIXTURE: &str = include_str!("data/jvm_habit_observers_fixture.txt");
const SEP: &str = "\u{1}";

fn unhex(h: &str) -> Option<String> {
    match h {
        "-" => None,
        "~" => Some(String::new()),
        _ => {
            let bytes: Vec<u8> = (0..h.len())
                .step_by(2)
                .map(|i| u8::from_str_radix(&h[i..i + 2], 16).unwrap())
                .collect();
            Some(String::from_utf8(bytes).unwrap())
        }
    }
}

fn plain(s: &str) -> Option<String> {
    (s != "-").then(|| s.to_string())
}

fn list(s: &str) -> Vec<String> {
    if s == "-" {
        Vec::new()
    } else {
        s.split(',').map(String::from).collect()
    }
}

fn executor(token: &str) -> TaskExecutor {
    if let Some(inner) = token.strip_prefix("dist:") {
        return TaskExecutor::Distributed {
            delegate: Box::new(executor(inner)),
        };
    }
    match token {
        "agent" => TaskExecutor::RoleAgent {
            role_id: "r".into(),
        },
        "human" => TaskExecutor::HumanApproval,
        "test" => TaskExecutor::TestRunner,
        _ => {
            let (kind, rest) = token.split_once(':').unwrap();
            match kind {
                "gha" => TaskExecutor::GitHubAction {
                    workflow: rest.into(),
                    git_ref: None,
                    context_input: None,
                    inputs: BTreeMap::new(),
                },
                "script" => TaskExecutor::Script {
                    language: rest.into(),
                },
                "deploy" => TaskExecutor::Deployment {
                    environment: rest.into(),
                },
                "repo" => TaskExecutor::RepositoryOperation {
                    operation: rest.into(),
                },
                "svc" => match rest.split_once(':') {
                    Some((s, o)) => TaskExecutor::ExternalService {
                        service: s.into(),
                        operation: Some(o.into()),
                    },
                    None => TaskExecutor::ExternalService {
                        service: rest.into(),
                        operation: None,
                    },
                },
                "nested" => TaskExecutor::NestedWorkflow {
                    workflow_definition_id: rest.into(),
                },
                other => panic!("unknown executor {other}"),
            }
        }
    }
}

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
        other => panic!("unknown status {other}"),
    }
}

struct Case {
    project: Project,
    definition: Definition,
    run: Run,
    habits: HashMap<String, bool>,
    proposable: BTreeSet<String>,
    seen: Vec<String>,
    enabled: bool,
    clerk: bool,
    expected: Vec<String>,
}

fn cases() -> Vec<Case> {
    let mut out: Vec<Case> = Vec::new();
    for line in FIXTURE.lines().filter(|l| !l.is_empty()) {
        let f: Vec<&str> = line.split('\t').collect();
        match f[0] {
            "CASE" => {
                out.push(Case {
                    project: Project {
                        id: String::new(),
                        repository: None,
                    },
                    definition: Definition::default(),
                    run: Run {
                        id: String::new(),
                        updated_at_epoch_millis: 0,
                        objective_untrusted: false,
                        task_runs: Vec::new(),
                        roles: Vec::new(),
                    },
                    habits: HashMap::new(),
                    proposable: BTreeSet::new(),
                    seen: Vec::new(),
                    enabled: true,
                    clerk: false,
                    expected: Vec::new(),
                });
            }
            "P" => {
                let c = out.last_mut().unwrap();
                c.project = Project {
                    id: f[1].into(),
                    repository: plain(f[2]).zip(plain(f[3])),
                };
            }
            "R" => {
                let c = out.last_mut().unwrap();
                c.run.id = f[1].into();
                c.run.updated_at_epoch_millis = f[2].parse().unwrap();
                c.run.objective_untrusted = f[3] == "1";
                c.run.roles = list(f[4]);
            }
            "D" => {
                let c = out.last_mut().unwrap();
                c.definition.redact_objective = f[1] == "1";
                c.definition.excluded_artifact_kinds = list(f[2]);
            }
            "T" => {
                let c = out.last_mut().unwrap();
                let task = Task {
                    id: f[1].into(),
                    name: unhex(f[2]).unwrap(),
                    depends_on: list(f[3]),
                    hold_output: f[4] == "1",
                    requires_verification: f[5] == "1",
                    executor: unhex(f[6]).map(|t| executor(&t)),
                    role_id: plain(f[7]),
                    effectful: f[8] == "1",
                    objective: unhex(f[9]).unwrap(),
                    acceptance_criteria: if f[10] == "-" {
                        Vec::new()
                    } else {
                        f[10].split(',').map(|h| unhex(h).unwrap()).collect()
                    },
                };
                c.definition.tasks.push(task);
            }
            "U" => {
                let c = out.last_mut().unwrap();
                c.run.task_runs.push(TaskRun {
                    id: f[1].into(),
                    task_id: f[2].into(),
                    status: status(f[3]),
                    attempt: f[4].parse().unwrap(),
                    executor: unhex(f[5]).map(|t| executor(&t)),
                    assigned_role_id: plain(f[6]),
                    assigned_provider_id: plain(f[7]),
                    failed_last: f[8] == "1",
                    input_tokens: plain(f[9]).map(|v| v.parse().unwrap()),
                    output_tokens: plain(f[10]).map(|v| v.parse().unwrap()),
                    artifacts: Vec::new(),
                });
            }
            "A" => {
                let c = out.last_mut().unwrap();
                let metadata = if f[4] == "-" {
                    BTreeMap::new()
                } else {
                    f[4].split(',')
                        .map(|kv| {
                            let (k, v) = kv.split_once('=').unwrap();
                            (unhex(k).unwrap(), unhex(v).unwrap())
                        })
                        .collect()
                };
                c.run
                    .task_runs
                    .last_mut()
                    .unwrap()
                    .artifacts
                    .push(Artifact {
                        kind: f[1].into(),
                        label: unhex(f[2]).unwrap(),
                        text_content: unhex(f[3]),
                        metadata,
                    });
            }
            "L" => {
                let c = out.last_mut().unwrap();
                c.enabled = f[1] == "1";
                c.habits = f[2]
                    .split(',')
                    .map(|kv| {
                        let (k, v) = kv.split_once('=').unwrap();
                        (k.to_string(), v == "A")
                    })
                    .collect();
                c.proposable = list(f[3]).into_iter().collect();
                c.seen = list(f[4]);
            }
            "K" => out.last_mut().unwrap().clerk = f[1] == "1",
            "X" => out.last_mut().unwrap().expected.push(format!(
                "{}\t{}\t{}",
                f[1],
                f[2],
                unhex(f[3]).unwrap()
            )),
            other => panic!("unknown line {other}"),
        }
    }
    out
}

fn none(s: Option<&str>) -> String {
    s.map_or("\u{2}none".to_string(), String::from)
}

fn trace_line(t: &ProcedureTrace) -> String {
    let flag = t.flag.as_ref().map(|f| {
        [
            f.source.name(),
            &f.author,
            &f.text,
            if f.tainted { "true" } else { "false" },
        ]
        .join(SEP)
    });
    let delib = t.deliberation.as_ref().map(|d| {
        [
            d.outcome.name(),
            &d.author,
            &d.text,
            &none(d.alternative.as_deref()),
            &none(d.alternative_operation.as_deref()),
        ]
        .join(SEP)
    });
    [
        "T",
        t.phase.name(),
        &t.workflow_id,
        &t.project_id,
        &t.task_run_id,
        &t.task_definition_id,
        &t.attempt.to_string(),
        &t.executor_kind,
        t.outcome.name(),
        &t.recorded_at_epoch_millis.to_string(),
        &none(t.operation.as_deref()),
        t.verification.name(),
        &none(t.environment.as_deref()),
        &none(flag.as_deref()),
        &none(delib.as_deref()),
    ]
    .join(SEP)
}

fn note_line(n: &PolicyNote) -> String {
    [
        "N",
        &n.workflow_run_id,
        &n.task_definition_id,
        if n.allow { "true" } else { "false" },
        &n.code,
        &n.subject_id,
        &n.resource_id,
        &n.reason,
        &n.occurred_at_epoch_millis.to_string(),
    ]
    .join(SEP)
}

fn source_line(s: &ReplaySourceRun) -> String {
    let context: Vec<String> = s
        .inputs
        .context
        .iter()
        .map(|c| format!("{}\u{3}{}", c.label, c.text))
        .collect();
    [
        "S",
        &s.workflow_run_id,
        &s.task_run_id,
        &s.attempt.to_string(),
        &s.role_id,
        &s.inputs.objective,
        &s.inputs.criteria.join("\u{2}"),
        &context.join("\u{2}"),
        &s.artifact_kind,
        &s.output,
        &s.prompt_tokens.to_string(),
        &s.output_tokens.to_string(),
        &s.at_epoch_millis.to_string(),
    ]
    .join(SEP)
}

/// A host that records every call, in order, as the effect the Java fixture names.
struct Recorder<'a> {
    case: &'a Case,
    seen: Vec<String>,
    log: Vec<String>,
}

impl ReplayHost for Recorder<'_> {
    fn enabled(&self) -> bool {
        self.case.enabled
    }
    fn has_seen(&self, key: &str) -> bool {
        self.seen.iter().any(|s| s == key)
    }
    fn mark_seen(&mut self, key: &str) {
        self.seen.push(key.into());
        self.log.push(["L", "seen", key].join(SEP));
    }
    fn record_source(&mut self, run: ReplaySourceRun) {
        self.log.push(source_line(&run));
    }
    fn decline(&mut self, habit_id: &str, reason: &str, at: i64) {
        self.log
            .push(["L", "decline", habit_id, reason, &at.to_string()].join(SEP));
    }
    fn record_miss(&mut self, reference: &str) {
        self.log.push(["L", "miss", reference].join(SEP));
    }
    fn approve_continued_use(&mut self, operation: &str) {
        self.log.push(["L", "approve", operation].join(SEP));
    }
    fn text_habit_active(&self, reference: &str) -> Option<bool> {
        self.case.habits.get(reference).copied()
    }
    fn proposable(&mut self, reference: &str) -> bool {
        self.case.proposable.contains(reference)
    }
    fn record_trace(&mut self, trace: ProcedureTrace) {
        self.log.push(trace_line(&trace));
    }
    fn append_note(&mut self, note: PolicyNote) {
        self.log.push(note_line(&note));
    }
}

fn clerk(sentence: &str, _operation: &str) -> Result<bool, ()> {
    let r = aive_memory::habits::kotlin::string_hash(sentence).rem_euclid(7);
    if r == 1 {
        Err(())
    } else {
        Ok(r % 2 == 0)
    }
}

fn run_case(case: &Case) -> Vec<String> {
    let mut out = Vec::new();
    let mut verification = ProcedureVerificationObserver::new();
    let mut decision = HabitDecisionObserver::new();
    let mut flag = HabitFlagObserver::new();
    let mut replay = HabitReplayObserver::new();
    let mut host = Recorder {
        case,
        seen: case.seen.clone(),
        log: Vec::new(),
    };
    let (p, d, r) = (&case.project, &case.definition, &case.run);
    for round in 1..=2 {
        for t in verification.observe(p, d, r) {
            out.push(format!("verification\t{round}\t{}", trace_line(&t)));
        }
        for t in decision.observe(p, d, r) {
            out.push(format!("decision\t{round}\t{}", trace_line(&t)));
        }
        let clerk_fn: &dyn Fn(&str, &str) -> Result<bool, ()> = &clerk;
        for t in flag.observe(p, d, r, case.clerk.then_some(clerk_fn)) {
            out.push(format!("flag\t{round}\t{}", trace_line(&t)));
        }
        host.log.clear();
        replay.observe(&mut host, p, d, r);
        for line in host.log.drain(..) {
            out.push(format!("replay\t{round}\t{line}"));
        }
        for c in replay.take_choices() {
            out.push(format!(
                "choice\t{round}\t{}",
                ["C", &c.run_id, &c.task_id, &c.role_id, &c.reference].join(SEP)
            ));
        }
    }
    out
}

#[test]
fn the_observers_make_the_effects_the_kotlin_observers_make() {
    let cases = cases();
    assert_eq!(cases.len(), 300);
    let mut counts: BTreeMap<String, usize> = BTreeMap::new();
    for (n, case) in cases.iter().enumerate() {
        let got = run_case(case);
        assert_eq!(got, case.expected, "case {n}");
        for e in &got {
            let mut parts = e.split('\t');
            let observer = parts.next().unwrap();
            let fields: Vec<&str> = e.split(SEP).collect();
            // A note is named by its code, a receipt by its phase, a ledger call by its verb.
            let kind = if fields[0].ends_with("\tN") {
                fields[4]
            } else {
                fields.get(1).copied().unwrap_or("")
            };
            *counts.entry(format!("{observer}/{kind}")).or_default() += 1;
        }
    }
    // The fixture must exercise every kind of effect, not only agree on nothing.
    for needed in [
        "verification/Verification",
        "decision/Deliberation",
        "flag/Flag",
        "replay/approve",
        "replay/decline",
        "replay/miss",
        "replay/seen",
        "replay/habit-invoked",
        "replay/habit-ref-ignored",
        "replay/habit-not-eligible",
        "replay/Verification",
        "choice/",
    ] {
        assert!(
            counts.keys().any(|k| k.starts_with(needed)),
            "no {needed} effect in the fixture: {counts:?}"
        );
    }
}

#[test]
fn a_rejection_outweighs_an_approval_and_a_missing_verdict_leaves_it_unknown() {
    let mut found = None;
    for c in cases() {
        let verified = ProcedureVerificationObserver::new()
            .observe(&c.project, &c.definition, &c.run)
            .into_iter()
            .find(|t| t.verification == ProcedureTraceVerification::Verified);
        if let Some(t) = verified {
            found = Some((c, t.task_definition_id));
            break;
        }
    }
    let (mut case, task) = found.expect("a verified case");
    let before = verification_of(&case.definition, &case.run, &task);
    assert_eq!(before, ProcedureTraceVerification::Verified);
    // Turn every reviewing artifact into a rejection: the verdict flips, whatever else it said.
    for run in &mut case.run.task_runs {
        for a in &mut run.artifacts {
            if a.kind == "Verification" || a.kind == "Review" {
                a.metadata.insert("verdict".into(), "reject".into());
            }
        }
    }
    let after = verification_of(&case.definition, &case.run, &task);
    assert_eq!(after, ProcedureTraceVerification::Rejected);
    assert_eq!(verdicts::parse(" Passed "), Some(ArtifactVerdict::Approve));
    assert_eq!(verdicts::parse("maybe"), None);
}
