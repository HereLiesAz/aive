//! The macro maker end to end over a source of habits, sequences and bodies; the Kotlin tests it follows
//! are `HabitStepReplayTest`, `HabitLaunchingTest`, `HabitLiveFiringTest` and the controller's recall tests.

use super::*;
use crate::habits::action::ActionGate;
use crate::habits::formation::{self, HabitSettings};
use crate::habits::json::Jv;
use crate::habits::sequences;
use std::cell::RefCell;
use std::collections::HashMap;

struct Src {
    habits: Vec<FormedHabit>,
    seqs: Vec<FormedSequence>,
    slotted: Vec<crate::habits::sequences::SlottedSequence>,
    bodies: RefCell<HashMap<String, ActionBody>>,
}

impl MacroSource for Src {
    fn workflow_id(&self) -> String {
        "wf".into()
    }

    fn habits(&self) -> Vec<FormedHabit> {
        self.habits.clone()
    }

    fn slotted_sequences(&self) -> Vec<crate::habits::sequences::SlottedSequence> {
        self.slotted.clone()
    }

    fn sequences(&self) -> Vec<FormedSequence> {
        self.seqs.clone()
    }

    fn body(&self, address: &str) -> Option<ActionBody> {
        self.bodies.borrow().get(address).cloned()
    }

    fn hold_body(&mut self, artifact: &ProcedureArtifact) {
        if let Some(b) = ActionBody::parse(&artifact.source) {
            self.bodies.borrow_mut().insert(artifact.digest.clone(), b);
        }
    }
}

fn body(args: &str, gate: ActionGate) -> ActionBody {
    ActionBody {
        operation: "mcp:srv/search_issues".into(),
        args: Jv::parse(args).unwrap(),
        gate,
        effect_hint: false,
    }
}

/// A source whose calls (`bodies`) were each made `uses` times.
fn source(bodies: &[ActionBody], uses: i64) -> Src {
    let mut traces = Vec::new();
    let mut map = HashMap::new();
    for (i, b) in bodies.iter().enumerate() {
        let address = b.address().unwrap();
        map.insert(address.clone(), b.clone());
        for u in 0..uses {
            traces.push(
                action_habits::receipt(
                    "run-1",
                    "p",
                    &format!("call-{i}-{u}"),
                    &address,
                    false,
                    10 + 10 * i as i64 + u,
                    b.gated(),
                    b.sensitive(),
                )
                .unwrap(),
            );
        }
    }
    Src {
        habits: formation::form(&traces, HabitSettings::default()),
        seqs: vec![],
        slotted: vec![],
        bodies: RefCell::new(map),
    }
}

fn state() -> ReplayLedgerState {
    ReplayLedgerState::default()
}

#[test]
fn an_event_that_says_every_cue_word_of_an_exact_call_recalls_its_habit() {
    let b = body(r#"{"query":"flaky test","limit":5}"#, ActionGate::None);
    let mut src = source(std::slice::from_ref(&b), 3);
    let refs = habit_refs_for(
        &mut src,
        Some(&state()),
        "CI says the flaky test is back",
        "CI says the flaky test is back",
    );
    assert_eq!(
        refs,
        [format!(
            "proc:{}@1",
            action_habits::operation_of(&b.address().unwrap())
        )]
    );
    assert!(habit_refs_for(
        &mut src,
        Some(&state()),
        "a different failure",
        "a different failure"
    )
    .is_empty());
    assert!(habit_refs_for(&mut src, None, "flaky test", "flaky test").is_empty());
    assert!(habit_refs_for(&mut src, Some(&state()), "  ", "  ").is_empty());
    // Two uses are not enough.
    assert!(habit_refs_for(
        &mut source(&[b], 2),
        Some(&state()),
        "flaky test",
        "flaky test"
    )
    .is_empty());
}

#[test]
fn a_fold_is_filled_from_the_event_and_its_call_is_held_and_resolves_to_the_fold() {
    let calls = [
        body(
            r#"{"query":"flaky test","spec":"LoginSpec","limit":5}"#,
            ActionGate::None,
        ),
        body(
            r#"{"query":"flaky test","spec":"CartSpec","limit":10}"#,
            ActionGate::None,
        ),
    ];
    let mut src = source(&calls, 2);
    // Two calls of two uses each: neither is eligible alone, the fold of four uses is.
    let refs = habit_refs_for(
        &mut src,
        Some(&state()),
        "flaky test in PaymentSpec, 25 failures",
        "flaky test in PaymentSpec, 25 failures",
    );
    assert_eq!(refs.len(), 1, "{refs:?}");
    let operation = refs[0]
        .strip_prefix("proc:")
        .unwrap()
        .strip_suffix("@1")
        .unwrap()
        .to_string();
    let address = action_habits::address_of(&operation).unwrap().to_string();
    let stored = src.body(&address).expect("the filled call is held");
    assert_eq!(stored.args.get("spec"), Some(&Jv::str("PaymentSpec")));
    assert_eq!(stored.args.get("limit"), Some(&Jv::number(25)));
    // The reference resolves to the fold's aggregate, and the approval shows the call.
    let Proposal::Proposed(task) = habit_ref_task(&src, Some(&state()), &refs[0], "habit-x") else {
        panic!("not proposed")
    };
    assert!(
        task.objective
            .starts_with("Call mcp:srv/search_issues with "),
        "{}",
        task.objective
    );
    assert!(task.objective.contains("PaymentSpec"));
    assert_eq!(
        task.executor,
        TaskExecutor::ExternalService {
            service: "mcp-action".into(),
            operation: Some(address)
        }
    );
    // An event that does not say the constants fills nothing.
    assert!(habit_refs_for(
        &mut src,
        Some(&state()),
        "deploy finished for PaymentSpec",
        "deploy finished for PaymentSpec"
    )
    .is_empty());
}

#[test]
fn a_sequence_the_event_recalls_replaces_its_single_steps() {
    let a = body(r#"{"query":"flaky test"}"#, ActionGate::None);
    let b = ActionBody {
        operation: "mcp:srv/comment".into(),
        args: Jv::parse(r#"{"text":"looking"}"#).unwrap(),
        gate: ActionGate::None,
        effect_hint: false,
    };
    let mut src = source(&[a.clone(), b.clone()], 3);
    let ops: Vec<String> = [&a, &b]
        .iter()
        .map(|x| action_habits::operation_of(&x.address().unwrap()))
        .collect();
    src.seqs = vec![FormedSequence {
        operations: ops.clone(),
        runs: 3,
        clean_runs: 3,
        last_seen_at_epoch_millis: 99,
        offered: true,
    }];
    let refs = habit_refs_for(
        &mut src,
        Some(&state()),
        "the flaky test again",
        "the flaky test again",
    );
    assert_eq!(
        refs,
        [sequences::ref_of(&ops)],
        "the chain, not its steps one by one"
    );
    let SequenceProposal::Proposed(tasks) =
        habit_sequence_tasks(&src, Some(&state()), &refs[0], "seq")
    else {
        panic!("refused")
    };
    assert_eq!(tasks.len(), 2);
    assert!(tasks[0]
        .objective
        .starts_with("Call mcp:srv/search_issues with "));
    assert_eq!(tasks[1].depends_on, ["seq-1"]);
    assert!(matches!(
        habit_sequence_tasks(&src, None, &refs[0], "seq"),
        SequenceProposal::Refused(_)
    ));
    assert!(matches!(
        habit_sequence_tasks(&src, Some(&state()), "seq:service:a>service:b", "seq"),
        SequenceProposal::Refused(_)
    ));
    assert!(matches!(
        habit_sequence_tasks(&src, Some(&state()), "proc:x@1", "seq"),
        SequenceProposal::Refused(_)
    ));
}

#[test]
fn a_plan_proposes_the_best_habit_for_an_objective_and_nothing_when_none_is_eligible() {
    let mk = |op: &str, verified: usize| {
        let mut h = FormedHabit::blank("GitHubAction", op, 5, 0);
        h.verified_uses = verified;
        h
    };
    let ok = state();
    let tasks = plan(
        &[mk("github-action:ci.yml", 3)],
        &[],
        "Run the ci build",
        &ok,
        "habit",
    );
    assert_eq!(tasks.len(), 1);
    assert_eq!(tasks[0].id, "habit-1");
    assert!(plan(
        &[mk("github-action:ci.yml", 2)],
        &[],
        "Run the ci build",
        &ok,
        "habit"
    )
    .is_empty());
    // A sequence of eligible habits whose first step the task names becomes chained steps.
    let (a, b) = (mk("github-action:ci.yml", 3), mk("deployment:staging", 3));
    let seq = FormedSequence {
        operations: vec![a.operation.clone(), b.operation.clone()],
        runs: 3,
        clean_runs: 3,
        last_seen_at_epoch_millis: 1,
        offered: true,
    };
    let chained = plan(
        &[a.clone(), b.clone()],
        std::slice::from_ref(&seq),
        "Run the ci build",
        &ok,
        "habit",
    );
    assert_eq!(chained.len(), 2);
    assert_eq!(chained[1].depends_on, [chained[0].id.clone()]);
    // With one step not yet approved three times since its last decline, the sequence is not proposed; the other habit alone still is.
    assert_eq!(
        plan(
            &[a, mk("deployment:staging", 2)],
            &[seq],
            "Run the ci build",
            &ok,
            "habit"
        )
        .len(),
        1
    );
}

#[test]
fn the_offer_text_joins_the_offers_and_the_keepers_catalogue() {
    let h = FormedHabit::blank("GitHubAction", "github-action:ci.yml", 5, 0);
    let src = Src {
        habits: vec![h],
        seqs: vec![],
        slotted: vec![],
        bodies: RefCell::default(),
    };
    let text =
        habit_offer_text(&src, Some(&state()), "please run CI again", 5 * 86_400_000).unwrap();
    assert!(text.contains("github-action:ci.yml: used 5 times"));
    assert!(habit_offer_text(&src, None, "write the release notes", 0).is_none());
}

#[test]
fn only_a_habit_that_handled_something_sensitive_asks() {
    // A call that needed the keeper's consent asks no more here: the server's own consent still answers for it.
    let b = body(r#"{"query":"flaky test"}"#, ActionGate::McpConsentEach);
    let src = source(std::slice::from_ref(&b), 3);
    let op = action_habits::operation_of(&b.address().unwrap());
    assert_eq!(action_habit_needs_approval(&src, &op), Some(false));
    let key = body(r#"{"query":"x y z","password":"p"}"#, ActionGate::None);
    let keyed = source(std::slice::from_ref(&key), 3);
    let kop = action_habits::operation_of(&key.address().unwrap());
    assert_eq!(action_habit_needs_approval(&keyed, &kop), Some(true));
    assert_eq!(
        action_habit_needs_approval(&src, "github-action:ci.yml"),
        None
    );
    let t = |n: &str| ProposedTask {
        id: "t".into(),
        name: format!("Habit: {n}"),
        objective: String::new(),
        executor: replay_executor("x"),
        depends_on: vec![],
    };
    assert_eq!(
        unasked_operations(&src, &[t(&op), t("github-action:ci.yml")]),
        [op, "github-action:ci.yml".to_string()]
            .into_iter()
            .collect()
    );
    assert!(unasked_operations(&keyed, &[t(&kop)]).is_empty());
}

fn step(id: &str, op: &str) -> ProposedTask {
    ProposedTask {
        id: id.into(),
        name: format!("Habit: {op}"),
        objective: "do it".into(),
        executor: replay_executor("x"),
        depends_on: vec![],
    }
}

#[test]
fn every_step_is_added_behind_its_own_approval_task_until_continued_use_is_approved() {
    let taken: HashSet<String> = ["build".to_string()].into_iter().collect();
    let tasks = [
        step("h-1", "deployment:staging"),
        step("h-2", "repository:merge"),
    ];
    let always_valid = |_: &[AddedStep]| true;
    let none_approved = |_: &str| false;
    let asked = add_proposed_tasks(
        &taken,
        &tasks,
        &["build".into()],
        &none_approved,
        &always_valid,
    )
    .unwrap();
    assert_eq!(
        asked
            .iter()
            .map(|a| a.approval_task_id.clone().unwrap())
            .collect::<Vec<_>>(),
        ["h-1-approval", "h-2-approval"]
    );
    assert_eq!(
        asked[0]
            .approval_objective
            .as_deref()
            .map(|o| o.contains("continued use")),
        Some(true)
    );
    // The step waits on its own approval; the first approval follows the task the habit is added after.
    assert_eq!(asked[0].task.depends_on, ["h-1-approval"]);
    // Approved continued use skips the approval of that operation only.
    let approved = |op: &str| op == "deployment:staging";
    let mixed =
        add_proposed_tasks(&taken, &tasks, &["build".into()], &approved, &always_valid).unwrap();
    assert_eq!(
        (
            mixed[0].approval_task_id.clone(),
            mixed[1].approval_task_id.clone()
        ),
        (None, Some("h-2-approval".into()))
    );
    assert_eq!(mixed[0].task.depends_on, ["build"]);
    // A step the graph rules require an approval for keeps its task, whatever the keeper approved.
    let graph_needs_gate = |added: &[AddedStep]| {
        added
            .iter()
            .all(|a| a.approval_task_id.is_some() || a.task.name != "Habit: deployment:staging")
    };
    let kept = add_proposed_tasks(
        &taken,
        &tasks,
        &["build".into()],
        &approved,
        &graph_needs_gate,
    )
    .unwrap();
    assert!(kept.iter().all(|a| a.approval_task_id.is_some()));
}

#[test]
fn a_proposal_that_clashes_repeats_or_follows_nothing_is_refused() {
    let taken: HashSet<String> = ["build".to_string(), "h-1".to_string()]
        .into_iter()
        .collect();
    let refused = |tasks: &[ProposedTask], after: &[String]| {
        add_proposed_tasks(&taken, tasks, after, &|_| false, &|_| true).unwrap_err()
    };
    let clash = refused(&[step("h-1", "deployment:staging")], &[]);
    assert_eq!(clash, AddRefusal::TakenIds(vec!["h-1".into()]));
    assert_eq!(clash.to_string(), "Task ids already in use: h-1");
    assert_eq!(refused(&[], &[]), AddRefusal::Nothing);
    assert_eq!(
        refused(&[step("h-2", "a:b"), step("h-2", "a:c")], &[]),
        AddRefusal::RepeatedIds
    );
    assert_eq!(
        refused(&[step("h-2", "a:b")], &["nowhere".into()]),
        AddRefusal::UndefinedTasks(vec!["nowhere".into()])
    );
    assert_eq!(
        refused(&[step("h-2", "a:b"), step("h-2-approval", "a:c")], &[]),
        AddRefusal::TakenApprovalId("h-2-approval".into())
    );
    assert_eq!(
        add_proposed_tasks(&taken, &[step("h-2", "a:b")], &[], &|_| false, &|_| false),
        Err(AddRefusal::InvalidGraph)
    );
}

#[test]
fn task_ids_and_operation_names_follow_the_kotlin_rules() {
    assert_eq!(
        habit_operation_of("Habit: github-action:ci.yml").as_deref(),
        Some("github-action:ci.yml")
    );
    assert_eq!(
        habit_operation_of("Habit step 2 of 3: deployment:x").as_deref(),
        Some("deployment:x")
    );
    assert_eq!(habit_operation_of("Run the build"), None);
    assert_eq!(habit_operation_of("Habit: "), None);
    assert_eq!(safe_id_part("build 2/x.y_z"), "build-2-x.y_z");
    assert_eq!(
        fire_prefix("build 2", "proc:github-action:ci.yml@1"),
        "habit-build-2-github-action-ci.yml-1"
    );
    assert_eq!(launch_prefix("proc:a:b@1"), "habit-launch-a-b-1");
}

#[test]
fn a_launch_plans_one_habit_or_a_chain_and_says_why_when_it_cannot() {
    let b = body(r#"{"query":"flaky test"}"#, ActionGate::None);
    let src = source(std::slice::from_ref(&b), 3);
    let reference = format!(
        "proc:{}@1",
        action_habits::operation_of(&b.address().unwrap())
    );
    let plan = plan_launch(&src, Some(&state()), &reference).unwrap();
    assert_eq!(plan.steps.len(), 1);
    assert!(plan.objective.starts_with("Call mcp:srv/search_issues"));
    assert!(plan.steps[0].id.starts_with("habit-launch-"));
    assert_eq!(
        plan_launch(&src, None, &reference).unwrap_err(),
        "Habit replay is off."
    );
    assert!(plan_launch(&src, Some(&state()), "proc:github-action:nope.yml@1").is_err());
}

#[test]
fn recording_an_action_writes_its_body_and_one_use_and_is_idempotent() {
    let mut store = SqlProcedureStore::open_in_memory("wf").unwrap();
    let ok = ActionRecord::new(
        "mcp:srv/search_issues",
        Jv::parse(r#"{"query":"flaky test"}"#).unwrap(),
        "found",
        false,
        ActionGate::McpConsentRun,
        false,
        100,
        120,
    )
    .unwrap();
    assert!(record_action(&mut store, "p", "task-run-1", &ok).unwrap());
    assert!(record_action(&mut store, "p", "task-run-1", &ok).unwrap());
    let held = store.read().unwrap();
    assert_eq!((held.artifacts.len(), held.traces.len()), (1, 1));
    assert_eq!(
        held.traces[0]
            .task_run_id
            .split(':')
            .take(3)
            .collect::<Vec<_>>(),
        ["action", "task-run-1", "100"]
    );
    assert_eq!(held.traces[0].recorded_at_epoch_millis, 120);
    let hs = formation::form(&held.traces, HabitSettings::default());
    assert!(!action_habits::only_reads(&hs[0]) && !action_habits::needs_approval(&hs[0]));
    // A call whose arguments look like a secret is kept like any other; one that is not an MCP call is not.
    let secret = ActionRecord::new(
        "mcp:srv/x",
        Jv::parse(r#"{"api_key":"abc"}"#).unwrap(),
        "",
        false,
        ActionGate::None,
        false,
        1,
        2,
    )
    .unwrap();
    assert!(record_action(&mut store, "p", "task-run-1", &secret).unwrap());
    assert_eq!(store.read().unwrap().traces.len(), 2);
    let cli = ActionRecord::new(
        "cli:claude/Bash",
        Jv::parse("{}").unwrap(),
        "",
        false,
        ActionGate::None,
        false,
        1,
        2,
    )
    .unwrap();
    assert!(!record_action(&mut store, "p", "task-run-1", &cli).unwrap());
    assert_eq!(store.read().unwrap().traces.len(), 2);
    // The sidecar finds the body again, by its address.
    let address = held.artifacts[0].digest.clone();
    assert_eq!(
        ActionBody::parse(&store.artifact(&address).unwrap().unwrap().source)
            .unwrap()
            .operation,
        "mcp:srv/search_issues"
    );
}

fn comment(args: &str, gate: ActionGate) -> ActionBody {
    ActionBody {
        operation: "mcp:srv/comment".into(),
        args: Jv::parse(args).unwrap(),
        gate,
        effect_hint: false,
    }
}

/// `runs` runs, each making the search and then the comment, with a different spec and issue each time.
fn chained_source(runs: usize, comment_gate: ActionGate) -> Src {
    let specs = ["LoginSpec", "CartSpec", "OrderSpec", "UserSpec"];
    let mut traces = Vec::new();
    let mut map = HashMap::new();
    #[allow(clippy::needless_range_loop)]
    for r in 0..runs {
        let calls = [
            body(
                &format!(r#"{{"query":"flaky test","spec":"{}"}}"#, specs[r]),
                ActionGate::None,
            ),
            comment(
                &format!(r#"{{"text":"looking","issue":{}}}"#, 10 + r),
                comment_gate,
            ),
        ];
        for (i, b) in calls.iter().enumerate() {
            let address = b.address().unwrap();
            map.insert(address.clone(), b.clone());
            traces.push(
                action_habits::receipt(
                    &format!("run-{r}"),
                    "p",
                    &format!("call-{r}-{i}"),
                    &address,
                    false,
                    100 * r as i64 + 10 * i as i64 + 10,
                    b.gated(),
                    b.sensitive(),
                )
                .unwrap(),
            );
        }
    }
    let frame_of = |operation: &str| {
        let body = map.get(action_habits::address_of(operation)?)?;
        Some(crate::habits::action::frame_of(body))
    };
    let slotted = sequences::form_slotted(
        &formation::executions(&traces),
        &frame_of,
        HabitSettings::default(),
    );
    Src {
        habits: formation::form(&traces, HabitSettings::default()),
        seqs: sequences::form(&traces, HabitSettings::default()),
        slotted,
        bodies: RefCell::new(map),
    }
}

const EVENT: &str = "flaky test in PaymentSpec, see issue 42";

#[test]
fn a_slotted_chain_is_filled_from_the_event_and_replays_as_a_chain() {
    let mut src = chained_source(3, ActionGate::None);
    assert!(src.seqs.is_empty(), "no exact call repeated");
    assert_eq!(src.slotted.len(), 1);
    let refs = habit_refs_for(&mut src, Some(&state()), EVENT, EVENT);
    assert_eq!(refs.len(), 1, "{refs:?}");
    let operations = sequences::operations_of(&refs[0]).expect("a chain reference");
    assert_eq!(operations.len(), 2);
    // Both filled calls are held and say what the event said.
    let first = body_of(&src, &operations[0]).unwrap();
    let second = body_of(&src, &operations[1]).unwrap();
    assert_eq!(first.args.get("spec"), Some(&Jv::Str("PaymentSpec".into())));
    assert_eq!(second.args.get("issue"), Some(&Jv::Lit("42".into())));
    assert_eq!(first.args.get("query"), Some(&Jv::Str("flaky test".into())));
    let SequenceProposal::Proposed(tasks) =
        habit_sequence_tasks(&src, Some(&state()), &refs[0], "t")
    else {
        panic!("the chain is proposed");
    };
    assert_eq!(tasks.len(), 2);
    assert_eq!(tasks[1].depends_on, [tasks[0].id.clone()]);
    assert!(tasks[0].objective.contains("PaymentSpec"));
    let plan = plan_launch(&src, Some(&state()), &refs[0]).unwrap();
    assert_eq!(plan.steps.len(), 2);
    // The steps of the chain are not also proposed one by one.
    assert!(refs.iter().all(|r| r.starts_with("seq:")));
}

#[test]
fn a_slotted_chain_is_not_recalled_when_the_event_cannot_fill_it() {
    let mut src = chained_source(3, ActionGate::None);
    for text in [
        // The first call's constant words are not said.
        "a new failure in PaymentSpec, see issue 42",
        // The spec has no single candidate.
        "flaky test in PaymentSpec and RefundSpec, see issue 42",
        // The number has no single candidate.
        "flaky test in PaymentSpec, issues 42 and 43",
        // Nothing to fill the number from.
        "flaky test in PaymentSpec",
    ] {
        // (A fold of one frame may still be recalled by itself: it is a habit of its own.)
        assert!(
            habit_refs_for(&mut src, Some(&state()), text, text)
                .iter()
                .all(|r| !r.starts_with("seq:")),
            "{text}"
        );
    }
    assert!(habit_refs_for(&mut src, None, EVENT, EVENT).is_empty());
    // Two runs are not a sequence, and not enough uses for a step to be eligible.
    let mut two = chained_source(2, ActionGate::None);
    assert!(two.slotted.is_empty());
    assert!(habit_refs_for(&mut two, Some(&state()), EVENT, EVENT).is_empty());
}

#[test]
fn a_filled_chain_keeps_the_gate_of_its_calls_and_asks_when_a_call_of_its_frame_was_sensitive() {
    let mut src = chained_source(3, ActionGate::McpConsentEach);
    let refs = habit_refs_for(&mut src, Some(&state()), EVENT, EVENT);
    let operations = sequences::operations_of(&refs[0]).unwrap();
    assert_eq!(
        operations
            .iter()
            .map(|op| body_of(&src, op).unwrap().gated())
            .collect::<Vec<_>>(),
        [false, true]
    );
    for op in &operations {
        assert_eq!(action_habit_needs_approval(&src, op), Some(false));
    }
    // One use of the second call's frame gave back a key: every call of that frame asks, the filled one too.
    let frame = frame_of(&body_of(&src, &operations[1]).unwrap());
    let bodies = src.bodies.borrow().clone();
    for h in &mut src.habits {
        let same = action_habits::address_of(&h.operation)
            .and_then(|a| bodies.get(a))
            .is_some_and(|b| frame_of(b) == frame);
        if same {
            h.slots.retain(|s| s.name != action_habits::SENSITIVE_SLOT);
        }
    }
    assert_eq!(
        action_habit_needs_approval(&src, &operations[0]),
        Some(false)
    );
    assert_eq!(
        action_habit_needs_approval(&src, &operations[1]),
        Some(true)
    );
}

#[test]
fn a_chain_whose_calls_were_made_exactly_is_left_to_the_exact_chain() {
    let a = body(
        r#"{"query":"flaky test","spec":"LoginSpec"}"#,
        ActionGate::None,
    );
    let b = comment(r#"{"text":"looking","issue":12}"#, ActionGate::None);
    let mut src = source(&[a.clone(), b.clone()], 3);
    src.seqs = vec![FormedSequence {
        operations: [&a, &b]
            .iter()
            .map(|x| action_habits::operation_of(&x.address().unwrap()))
            .collect(),
        runs: 3,
        clean_runs: 3,
        last_seen_at_epoch_millis: 40,
        offered: true,
    }];
    let refs = habit_refs_for(
        &mut src,
        Some(&state()),
        "flaky test in LoginSpec",
        "flaky test in LoginSpec",
    );
    assert_eq!(refs.len(), 1, "{refs:?}");
    assert!(refs[0].starts_with("seq:"));
    assert!(src.slotted.is_empty());
}
