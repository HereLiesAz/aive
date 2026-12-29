//! What the observers read of an agent's text, what a clerk may do, and the replay observer over a real ledger.

use super::*;
use crate::habits::replay::HabitFormationSettings;
use std::cell::Cell;

const CI: &str = "github-action:ci.yml";

fn text(kind: &str, content: &str) -> Artifact {
    Artifact {
        kind: kind.into(),
        label: "Notes".into(),
        text_content: Some(content.into()),
        metadata: [(PROVENANCE_KEY.to_string(), "AgentArtifact".to_string())].into(),
    }
}

fn task(id: &str, depends_on: &[&str], executor: TaskExecutor) -> Task {
    Task {
        id: id.into(),
        name: id.into(),
        objective: "Write the note".into(),
        acceptance_criteria: vec![],
        depends_on: depends_on.iter().map(|d| d.to_string()).collect(),
        hold_output: false,
        requires_verification: false,
        executor: Some(executor),
        role_id: Some("writer".into()),
        effectful: false,
    }
}

fn done(task_id: &str, artifacts: Vec<Artifact>) -> TaskRun {
    TaskRun {
        id: format!("tr-{task_id}"),
        task_id: task_id.into(),
        status: RunStatus::Completed,
        attempt: 1,
        executor: None,
        assigned_role_id: None,
        assigned_provider_id: None,
        failed_last: false,
        input_tokens: Some(10),
        output_tokens: Some(5),
        artifacts,
    }
}

fn agent() -> TaskExecutor {
    TaskExecutor::RoleAgent {
        role_id: "writer".into(),
    }
}

fn action(workflow: &str) -> TaskExecutor {
    TaskExecutor::GitHubAction {
        workflow: workflow.into(),
        git_ref: None,
        context_input: None,
        inputs: BTreeMap::new(),
    }
}

fn project() -> Project {
    Project {
        id: "p".into(),
        repository: None,
    }
}

fn run_of(task_runs: Vec<TaskRun>) -> Run {
    Run {
        id: "wf".into(),
        updated_at_epoch_millis: 100,
        objective_untrusted: false,
        task_runs,
        roles: vec!["writer".into()],
    }
}

/// An agent that read the results of two finished runs and wrote `content`.
fn handled(content: &str) -> (Definition, Run) {
    let definition = Definition {
        tasks: vec![
            task("ci", &[], action("ci.yml")),
            task("release", &[], action("release.yml")),
            task("report", &["ci", "release"], agent()),
        ],
        ..Definition::default()
    };
    let run = run_of(vec![
        done("ci", vec![]),
        done("release", vec![]),
        done("report", vec![text("Document", content)]),
    ]);
    (definition, run)
}

fn flag_text(t: &ProcedureTrace) -> &str {
    &t.flag.as_ref().unwrap().text
}

#[test]
fn every_warning_an_agent_wrote_is_in_the_flag_however_long_its_text() {
    let warnings: Vec<String> = (1..=8)
        .map(|i| format!("The build failed in stage {i} and was retried."))
        .collect();
    let content = format!("{}\n{}", "Plain prose. ".repeat(500), warnings.join(" "));
    let (definition, run) = handled(&content);
    let flags = HabitFlagObserver::new().observe(&project(), &definition, &run, None);
    let of_ci = flags
        .iter()
        .find(|t| t.operation.as_deref() == Some(CI))
        .unwrap();
    assert_eq!(flag_text(of_ci), warnings.join(" "));
    // The other habit it was about has a receipt of its own.
    assert_eq!(flags.len(), 2);
    assert_ne!(flags[0].receipt_key(), flags[1].receipt_key());
}

#[test]
fn a_clerk_adds_to_what_the_recognizer_kept_and_is_asked_once() {
    let content = "The build failed twice. The deploy step was slower than usual today.";
    let (mut definition, run) = handled(content);
    definition.tasks[2].depends_on = vec!["ci".into()];
    let asked = Cell::new(0);
    let answer = Cell::new(Ok(true));
    let clerk = |sentence: &str, operation: &str| {
        asked.set(asked.get() + 1);
        assert_eq!(operation, CI);
        assert!(sentence.contains("slower"), "asked about {sentence}");
        answer.get()
    };
    let mut observer = HabitFlagObserver::new();
    let flags = observer.observe(&project(), &definition, &run, Some(&clerk));
    assert_eq!(flag_text(&flags[0]), content);
    assert!(observer
        .observe(&project(), &definition, &run, Some(&clerk))
        .is_empty());
    assert_eq!(asked.get(), 1);
    // A clerk that says no, or fails, takes nothing away.
    for no in [Ok(false), Err(())] {
        answer.set(no);
        let flags = HabitFlagObserver::new().observe(&project(), &definition, &run, Some(&clerk));
        assert_eq!(flag_text(&flags[0]), "The build failed twice.");
    }
}

#[test]
fn every_decision_is_recorded_wherever_it_stands_in_the_text() {
    let lines: Vec<String> = (1..=6)
        .map(|i| format!("HABIT-DECISION: github-action:job{i}.yml | stands | reason {i}"))
        .collect();
    let content = format!("{}\n{}", "x".repeat(9000), lines.join("\n"));
    let definition = Definition {
        tasks: vec![task("decide", &[], agent())],
        ..Definition::default()
    };
    let run = run_of(vec![done("decide", vec![text("Document", &content)])]);
    let made = HabitDecisionObserver::new().observe(&project(), &definition, &run);
    assert_eq!(made.len(), 6);
}

fn ledger() -> HabitReplayLedger {
    HabitReplayLedger::open_in_memory(HabitFormationSettings::default()).unwrap()
}

/// The keeper approved the task in front of a habit's step.
fn approved_gate() -> (Definition, Run) {
    let definition = Definition {
        tasks: vec![Task {
            name: format!("{GATE_PREFIX}{STEP_PREFIX}{CI}"),
            ..task("gate", &[], TaskExecutor::HumanApproval)
        }],
        ..Definition::default()
    };
    (definition, run_of(vec![done("gate", vec![])]))
}

fn pass(
    observer: &mut HabitReplayObserver,
    ledger: &mut HabitReplayLedger,
    (definition, run): &(Definition, Run),
) -> Result<(Vec<ProcedureTrace>, Vec<PolicyNote>), LedgerError> {
    observe_with_ledger(
        observer,
        ledger,
        true,
        &|_| true,
        &project(),
        definition,
        run,
    )
}

#[test]
fn an_old_approval_read_again_after_a_restart_does_not_undo_the_keepers_revoke() {
    let scene = approved_gate();
    let mut ledger = ledger();
    pass(&mut HabitReplayObserver::new(), &mut ledger, &scene).unwrap();
    assert!(ledger.state().continued_use_approved(CI));
    ledger.revoke_continued_use(CI).unwrap();
    // A restart: the observer is new, the ledger is not.
    pass(&mut HabitReplayObserver::new(), &mut ledger, &scene).unwrap();
    assert!(!ledger.state().continued_use_approved(CI));
}

#[test]
fn more_choices_than_a_former_queue_held_all_wait() {
    let references: Vec<String> = (0..40)
        .map(|i| format!("/habit proc:github-action:job{i}.yml@1"))
        .collect();
    let definition = Definition {
        tasks: vec![task("choose", &[], agent())],
        ..Definition::default()
    };
    let run = run_of(vec![done(
        "choose",
        vec![text("Document", &references.join("\n"))],
    )]);
    let mut ledger = ledger();
    for i in 0..40 {
        ledger
            .approve_continued_use(&format!("github-action:job{i}.yml"))
            .unwrap();
    }
    let mut observer = HabitReplayObserver::new();
    let scene = (definition, run);
    pass(&mut observer, &mut ledger, &scene).unwrap();
    assert_eq!(observer.take_choices().len(), 40);
}
