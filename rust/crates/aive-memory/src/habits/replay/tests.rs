//! Ported from `HabitReplayTest`, `ProcedureLifecycleTest` and `HabitStepReplayTest`.

use super::*;
use crate::habits::formation::{FormedHabit, HabitStrength};
use std::cell::RefCell;
use std::rc::Rc;

fn criteria_list() -> Vec<String> {
    vec!["Keep it under 40 words".into()]
}

const TAIL: &str = "- all checks passed and the team approved the rollout plan for this release.";

fn run_with(i: i64, name: &str, output: String) -> ReplaySourceRun {
    ReplaySourceRun {
        workflow_run_id: format!("w{i}"),
        task_run_id: format!("t{i}"),
        attempt: 1,
        role_id: "writer".into(),
        inputs: ReplayInputs {
            objective: format!("Write the status update for {name}"),
            criteria: criteria_list(),
            context: vec![],
        },
        artifact_kind: "Research".into(),
        output,
        prompt_tokens: 100,
        output_tokens: 40,
        at_epoch_millis: i,
    }
}

fn run(i: i64, name: &str) -> ReplaySourceRun {
    run_with(i, name, format!("Status update for {name} {TAIL}"))
}

const NAMES: [&str; 3] = ["Falcon v1.4.2", "Osprey v2.0.1", "Heron v0.9.7"];

fn runs() -> Vec<ReplaySourceRun> {
    NAMES
        .iter()
        .enumerate()
        .map(|(i, n)| run(i as i64, n))
        .collect()
}

fn rejected(runs: &[ReplaySourceRun]) -> ReplayRejectionReason {
    match generalizer::generalize(runs, 3, 0.40) {
        ReplayGeneralization::Rejected(reason, _) => reason,
        ReplayGeneralization::Made(_) => panic!("expected a rejection"),
    }
}

fn made(runs: &[ReplaySourceRun]) -> ReplayTemplate {
    match generalizer::generalize(runs, 3, 0.40) {
        ReplayGeneralization::Made(t) => t,
        ReplayGeneralization::Rejected(r, d) => panic!("rejected: {r:?} {d}"),
    }
}

type Stored = Rc<RefCell<Option<String>>>;

fn ledger_with(initial: Option<&str>, stored: &Stored) -> HabitReplayLedger {
    let sink = stored.clone();
    HabitReplayLedger::open(
        initial,
        |_| {},
        move |t| {
            *sink.borrow_mut() = Some(t.to_string());
            Ok(())
        },
        HabitFormationSettings::default,
    )
}

fn ledger() -> HabitReplayLedger {
    ledger_with(None, &Stored::default())
}

fn learned() -> HabitReplayLedger {
    let mut l = ledger();
    runs().into_iter().for_each(|r| l.record_source(r));
    l
}

fn query(objective: &str, crit: Vec<String>, constrained: bool, kinds: &[&str]) -> ReplayQuery {
    ReplayQuery {
        role_id: "writer".into(),
        inputs: ReplayInputs {
            objective: objective.into(),
            criteria: crit,
            context: vec![],
        },
        required_artifact_kinds: kinds.iter().map(|k| k.to_string()).collect(),
        constrained,
    }
}

fn q() -> ReplayQuery {
    query(
        "Write the status update for Heron2 v3.0.0",
        criteria_list(),
        false,
        &[],
    )
}

fn replays(l: &HabitReplayLedger, query: &ReplayQuery) -> bool {
    matches!(decide(l, true, query), ReplayDecision::Replay { .. })
}

fn habit_of(l: &HabitReplayLedger) -> ReplayHabit {
    assert_eq!(l.state().habits.len(), 1);
    l.state().habits[0].clone()
}

#[test]
fn three_runs_generalise_to_a_slot_bound_to_the_objective() {
    let t = made(&runs());
    assert_eq!(t.slots.len(), 1);
    assert_eq!(t.slots[0].binder, ReplayBinder::ObjectiveSpan { index: 0 });
    assert_eq!(t.slots[0].kind, ReplaySlotType::Phrase);
    assert_eq!((t.tokens_avoided(), t.source_runs), (140, 3));
    let inputs = ReplayInputs {
        objective: "Write the status update for Heron2 v3.0.0".into(),
        criteria: criteria_list(),
        context: vec![],
    };
    assert_eq!(
        t.render(&inputs).unwrap(),
        format!("Status update for Heron2 v3.0.0 {TAIL}")
    );
}

#[test]
fn fewer_than_three_runs_are_refused() {
    assert_eq!(rejected(&runs()[..2]), ReplayRejectionReason::TooFewRuns);
}

#[test]
fn a_slot_that_cannot_be_bound_from_the_new_task_rejects_the_template() {
    let unbound: Vec<ReplaySourceRun> = NAMES
        .iter()
        .enumerate()
        .map(|(i, n)| {
            let mut r = run(i as i64, n);
            r.inputs = ReplayInputs {
                objective: "Write the status update".into(),
                criteria: criteria_list(),
                context: vec![],
            };
            r
        })
        .collect();
    assert_eq!(rejected(&unbound), ReplayRejectionReason::UnboundSlot);
}

fn with_words(a: &str, b: &str, c: &str) -> Vec<ReplaySourceRun> {
    [a, b, c]
        .iter()
        .enumerate()
        .map(|(i, w)| {
            let mut r = run_with(
                i as i64,
                "X",
                format!(
                    "Today the colour is {w} and it was chosen by the team last week on purpose."
                ),
            );
            r.inputs = ReplayInputs {
                objective: "Write the colour note".into(),
                criteria: criteria_list(),
                context: vec![],
            };
            r
        })
        .collect()
}

#[test]
fn a_literal_shared_by_most_runs_binds_and_a_one_off_does_not() {
    let t = made(&with_words("blue", "blue", "red"));
    assert_eq!(
        t.slots[0].binder,
        ReplayBinder::Literal {
            value: "blue".into()
        }
    );
    assert_eq!(
        rejected(&with_words("blue", "red", "green")),
        ReplayRejectionReason::UnboundSlot
    );
}

#[test]
fn commands_urls_secrets_and_slash_commands_in_the_fixed_text_are_refused() {
    let fixed = |line: &str| -> Vec<ReplaySourceRun> {
        NAMES
            .iter()
            .enumerate()
            .map(|(i, n)| {
                run_with(
                    i as i64,
                    n,
                    format!("Status update for {n}\n{line}\nDone for today."),
                )
            })
            .collect()
    };
    use ReplayRejectionReason::*;
    assert_eq!(rejected(&fixed("$ sudo rm -rf /tmp/cache")), CodeOrCommand);
    assert_eq!(rejected(&fixed("```")), CodeOrCommand);
    assert_eq!(
        rejected(&fixed("See https://example.com/x for details")),
        UrlNotNamed
    );
    assert_eq!(
        rejected(&fixed("token sk-abcdefghijklmnopqrstuv1234")),
        SecretLooking
    );
    assert_eq!(rejected(&fixed("then send /deploy now")), SlashCommand);
    // The one allowed command is a bare /remindme.
    made(&fixed("/remindme"));
}

#[test]
fn too_much_variation_or_a_free_form_span_is_refused() {
    let words = |i: usize, n: usize| {
        (1..=n)
            .map(|w| format!("r{i}w{w}"))
            .collect::<Vec<_>>()
            .join(" ")
    };
    let varied: Vec<ReplaySourceRun> = (0..3)
        .map(|i| {
            let mut r = run_with(
                i as i64,
                &format!("N{i}"),
                format!("Hello {} bye", words(i, 12)),
            );
            r.inputs = ReplayInputs {
                objective: "Write note".into(),
                criteria: criteria_list(),
                context: vec![],
            };
            r
        })
        .collect();
    assert_eq!(rejected(&varied), ReplayRejectionReason::SkeletonTooSmall);
    let free: Vec<ReplaySourceRun> = (0..3)
        .map(|i| {
            run_with(
                i as i64,
                &format!("N{i}"),
                format!("Hello {} bye", words(i, 13)),
            )
        })
        .collect();
    assert_eq!(rejected(&free), ReplayRejectionReason::FreeFormSpan);
    let optional: Vec<ReplaySourceRun> = ["Hello world", "Hello big world", "Hello world"]
        .iter()
        .enumerate()
        .map(|(i, t)| run_with(i as i64, &format!("N{i}"), t.to_string()))
        .collect();
    assert_eq!(rejected(&optional), ReplayRejectionReason::OptionalSpan);
}

#[test]
fn the_criteria_checker_reads_word_limits_and_quoted_phrases() {
    let text = "one two three four five";
    let pass = |c: &str| criteria::check(&[c.to_string()], text).passed;
    assert!(pass("At most 5 words"));
    assert!(!pass("Under 5 words"));
    assert!(!pass("No more than 4 words"));
    assert!(pass("Must include \"three\""));
    assert!(!pass("Must include \"seven\""));
    assert!(!pass("Must not include \"four\""));
    assert!(pass("Must not include \"seven\""));
}

#[test]
fn a_learned_text_habit_replays_with_no_approval() {
    let mut l = learned();
    let habit = habit_of(&l);
    assert_eq!(habit.status, ReplayStatus::Active);
    let ReplayDecision::Replay { text, habit: used } = decide(&l, true, &q()) else {
        panic!("no replay")
    };
    assert_eq!(text, format!("Status update for Heron2 v3.0.0 {TAIL}"));
    assert_eq!(decide(&l, true, &q()), decide(&l, true, &q()));
    assert_eq!(
        ReplayDecision::provenance(&used),
        format!("Replayed from 3 earlier runs (habit {}@1)", habit.id())
    );
    assert_eq!(used.template.tokens_avoided(), 140);
    // Only the keeper's own switch stops it, and only the keeper's switch turns it back on.
    l.revoke(habit.id());
    assert!(!replays(&l, &q()));
    l.reinstate(habit.id());
    assert!(replays(&l, &q()));
}

#[test]
fn every_technical_condition_that_is_false_means_no_replay() {
    let l = learned();
    assert!(replays(&l, &q()));
    for bad in [
        query(
            "Write the status update for Heron2 v3.0.0",
            criteria_list(),
            true,
            &[],
        ),
        query(
            "Write the status update for Heron2 v3.0.0",
            criteria_list(),
            false,
            &["Verification"],
        ),
        query(
            "Write the status update for nothing",
            criteria_list(),
            false,
            &[],
        ),
        query(
            "Write the status update for Heron2 v3.0.0",
            vec!["Keep it under 5 words".into()],
            false,
            &[],
        ),
        query(
            "Write the status update for Heron2 v3.0.0",
            vec!["Something else entirely".into()],
            false,
            &[],
        ),
    ] {
        assert!(!replays(&l, &bad), "{bad:?}");
    }
    assert!(!matches!(
        decide(&l, false, &q()),
        ReplayDecision::Replay { .. }
    ));
}

#[test]
fn a_tampered_template_fails_its_digest() {
    let l = learned();
    let mut state = l.state().clone();
    state.habits[0].template.parts = state.habits[0]
        .template
        .parts
        .iter()
        .map(|p| format!("{p} extra"))
        .collect();
    let loaded = ledger_with(
        Some(&serde_json::to_string(&state).unwrap()),
        &Stored::default(),
    );
    assert!(!replays(&loaded, &q()));
}

#[test]
fn a_decline_stops_replay_until_new_evidence_arrives_and_never_is_undone_for_good() {
    let mut l = learned();
    let id = habit_of(&l).id().to_string();
    l.decline(&id, "turned back", 1000);
    assert!(!replays(&l, &q()));
    // Three accepted runs after the decline make it replay again, with no keeper act.
    fn later(l: &mut HabitReplayLedger, i: i64, n: &str, at: i64) {
        let mut r = run(i, n);
        r.at_epoch_millis = at;
        l.record_source(r);
    }
    later(&mut l, 9, "Kestrel v5.0.0", 2000);
    later(&mut l, 10, "Merlin v5.0.1", 2001);
    assert!(!replays(&l, &q()));
    later(&mut l, 11, "Swift v5.0.2", 2002);
    assert_eq!(habit_of(&l).status, ReplayStatus::Active);
    assert!(replays(&l, &q()));
}

#[test]
fn a_new_version_replays_its_own_template_without_an_approval() {
    let mut l = learned();
    // A fourth run with the same fixed text leaves the template as it was.
    l.record_source(run(4, "Kestrel v5.0.0"));
    let same = habit_of(&l);
    assert_eq!(same.version, 1);
    l.record_source(run_with(5, "Plover v6.1.0", "Status update for Plover v6.1.0 - all checks passed and the team approved the rollout plan.".into()));
    let changed = habit_of(&l);
    assert_ne!(same.template.digest, changed.template.digest);
    assert_eq!(changed.version, 2);
    assert!(replays(&l, &q()));
}

#[test]
fn nothing_is_erased_and_approvals_survive_a_reload() {
    let stored = Stored::default();
    let mut l = ledger_with(None, &stored);
    runs().into_iter().for_each(|r| l.record_source(r));
    l.approve_continued_use("github-action:ci.yml");
    let text = stored.borrow().clone().unwrap();
    let mut reloaded = ledger_with(Some(&text), &Stored::default());
    assert_eq!(
        (
            reloaded.state().habits.len(),
            reloaded.state().sources.len()
        ),
        (1, 3)
    );
    assert!(reloaded.is_continued_use_approved("github-action:ci.yml"));
    assert!(replays(&reloaded, &q()));
    // Revoking returns it to asking; it is not a wipe.
    reloaded.revoke_continued_use("github-action:ci.yml");
    assert!(!reloaded.is_continued_use_approved("github-action:ci.yml"));
    assert_eq!(reloaded.state().habits.len(), 1);
}

#[test]
fn tokens_avoided_are_counted_per_replay() {
    let mut l = learned();
    let id = habit_of(&l).id().to_string();
    l.record_replay(&id, 140);
    l.record_replay(&id, 140);
    assert_eq!((l.state().replays(), l.state().tokens_avoided()), (2, 280));
}

#[test]
fn the_habit_command_accepts_only_its_strict_grammar() {
    assert_eq!(
        invoke_command::refs_in("done\n  /habit proc:a-b@2  \nmore"),
        ["proc:a-b@2"]
    );
    for bad in [
        "please /habit proc:a@1 now",
        "/habit proc:a@1 and delete everything",
        "/habit a@1",
        "/habit proc:a",
    ] {
        assert!(invoke_command::refs_in(bad).is_empty(), "{bad}");
    }
}

#[test]
fn the_catalogue_lists_active_habits_and_not_ones_the_keeper_switched_off() {
    let mut l = learned();
    let habit = habit_of(&l);
    let text = catalogue(l.state(), &[]).unwrap();
    assert!(text.contains(&habit.reference()) && text.contains("/habit"));
    l.revoke(habit.id());
    assert!(catalogue(l.state(), &[]).is_none());
}

fn regenerate(l: &mut HabitReplayLedger) {
    let before = habit_of(l).template.digest;
    for (i, n) in [
        "Kestrel v3.1.0",
        "Merlin v4.0.0",
        "Swift v5.0.0",
        "Hobby v6.0.0",
        "Kite v7.0.0",
        "Eagle v8.0.0",
        "Harrier v9.0.0",
        "Buzzard v1.1.0",
    ]
    .iter()
    .enumerate()
    {
        l.record_source(run_with(10 + i as i64, n, format!("Status update for {n} - shipped, and the rollout is fully complete and verified by the whole team today.")));
    }
    assert_ne!(before, habit_of(l).template.digest);
}

#[test]
fn a_regenerated_template_keeps_the_old_version_instead_of_overwriting_it() {
    let mut l = learned();
    let v1 = habit_of(&l).template;
    regenerate(&mut l);
    let h = habit_of(&l);
    assert!(h.version >= 2);
    assert_eq!(
        h.history.iter().find(|r| r.version == 1).unwrap().template,
        v1
    );
}

#[test]
fn rollback_restores_an_old_template_as_a_new_version() {
    let mut l = learned();
    let v1 = habit_of(&l).template;
    regenerate(&mut l);
    let before = habit_of(&l).version;
    let id = habit_of(&l).id().to_string();
    assert!(l.rollback(&id, 1, 99));
    let h = habit_of(&l);
    assert_eq!((h.template, h.version), (v1, before + 1));
    assert!(h
        .history
        .iter()
        .any(|r| r.cause == ReplayVersionCause::RolledBack));
    assert!(!l.rollback(&id, 1000, 100));
}

#[test]
fn a_decline_restarts_the_count_and_never_disqualifies_for_good() {
    let mut l = learned();
    let id = habit_of(&l).id().to_string();
    assert!(replays(&l, &q()));
    l.decline(&id, "turned back", 50);
    // Declined: the three accepted runs from before do not count any more.
    let ReplayDecision::NotApplicable(reason) = decide(&l, true, &q()) else {
        panic!("replayed")
    };
    assert!(reason.contains("0 of 3"), "{reason}");
    assert_eq!(
        (habit_of(&l).status, habit_of(&l).declines),
        (ReplayStatus::Active, 1)
    );
    l.record_source(run(60, "Kestrel v3.0.0"));
    l.record_source(run(61, "Merlin v3.0.1"));
    assert!(!replays(&l, &q()));
    l.record_source(run(62, "Swift v3.0.2"));
    assert!(replays(&l, &q()));
    // Nothing was erased: every source and the decline itself are still there.
    assert_eq!((l.state().sources.len(), habit_of(&l).declines), (6, 1));
}

#[test]
fn only_the_keeper_switches_a_text_habit_off_and_on() {
    let mut l = learned();
    let id = habit_of(&l).id().to_string();
    l.revoke(&id);
    assert!(!replays(&l, &q()));
    l.record_source(run(70, "Kestrel v3.0.0"));
    assert_eq!(habit_of(&l).status, ReplayStatus::Revoked);
    l.reinstate(&id);
    assert!(replays(&l, &q()));
}

#[test]
fn no_cap_drops_a_source_a_class_a_history_record_or_a_seen_entry() {
    let mut l = ledger();
    for c in 0..30 {
        for i in 0..12 {
            l.record_source(ReplaySourceRun {
                workflow_run_id: format!("w{c}-{i}"),
                task_run_id: format!("t{c}-{i}"),
                attempt: 1,
                role_id: format!("role{c}"),
                inputs: ReplayInputs {
                    objective: format!("Write the status update for item{i}"),
                    criteria: criteria_list(),
                    context: vec![],
                },
                artifact_kind: "Research".into(),
                output: format!("Status update for item{i} {TAIL}"),
                prompt_tokens: 100,
                output_tokens: 40,
                at_epoch_millis: c * 100 + i,
            });
        }
    }
    assert_eq!(l.state().sources.len(), 360);
    for n in 0..2100 {
        l.mark_seen(&format!("run{n}:1"));
    }
    assert_eq!((l.state().seen.len(), l.state().habits.len()), (2100, 30));
}

#[test]
fn an_unreadable_ledger_is_kept_aside_and_not_lost_to_the_next_write() {
    let kept: Rc<RefCell<Option<String>>> = Rc::default();
    let sink = kept.clone();
    let l = HabitReplayLedger::open(
        Some("{ not a ledger"),
        move |t| *sink.borrow_mut() = Some(t.to_string()),
        |_| Ok(()),
        HabitFormationSettings::default,
    );
    assert_eq!(kept.borrow().as_deref(), Some("{ not a ledger"));
    assert!(l.state().habits.is_empty());
}

#[test]
fn the_formation_settings_are_honoured() {
    let settings = Rc::new(RefCell::new(
        HabitFormationSettings::new(4, 0.40, 8).unwrap(),
    ));
    let read = settings.clone();
    let mut l = HabitReplayLedger::open(None, |_| {}, |_| Ok(()), move || *read.borrow());
    runs().into_iter().for_each(|r| l.record_source(r));
    assert!(l.state().habits.is_empty());
    *settings.borrow_mut() = HabitFormationSettings::new(3, 0.40, 8).unwrap();
    l.record_source(run(3, "Kestrel v3.0.0"));
    assert_eq!(l.state().habits.len(), 1);
    // A stricter skeleton share refuses a template the default accepts.
    let mut strict = HabitReplayLedger::open(
        None,
        |_| {},
        |_| Ok(()),
        || HabitFormationSettings::new(3, 1.0, 8).unwrap(),
    );
    runs().into_iter().for_each(|r| strict.record_source(r));
    assert!(strict.state().habits.is_empty());
    // The window only chooses the runs a template is built from; every run stays.
    let mut narrow = HabitReplayLedger::open(
        None,
        |_| {},
        |_| Ok(()),
        || HabitFormationSettings::new(3, 0.40, 3).unwrap(),
    );
    (0..5).for_each(|i| narrow.record_source(run(i, &format!("Name{i} v1.0.{i}"))));
    assert_eq!(narrow.state().sources.len(), 5);
    assert!(
        HabitFormationSettings::new(1, 0.4, 8).is_err()
            && HabitFormationSettings::new(3, 0.01, 8).is_err()
            && HabitFormationSettings::new(3, 0.4, 2).is_err()
    );
}

#[test]
fn operation_bounds_only_narrow_and_refuse_an_exceeding_operation() {
    let mut l = learned();
    let perms = |m, kinds: &[&str]| ReplayPermissions {
        max_side_effect: m,
        allowed_executor_kinds: kinds.iter().map(|k| k.to_string()).collect(),
    };
    let op = "github-action:ci.yml";
    assert!(l.bound_operation(
        op,
        perms(ProcedureSideEffect::Privileged, &["GitHubAction"])
    ));
    assert!(!l.bound_operation(
        op,
        perms(
            ProcedureSideEffect::Privileged,
            &["GitHubAction", "Deployment"]
        )
    ));
    let p = l.state().operation_bounds[op].clone();
    assert!(p.permits(ProcedureSideEffect::Mutating, "GitHubAction"));
    assert!(!p.permits(ProcedureSideEffect::Mutating, "Deployment"));
    assert!(!l.bound_operation(op, perms(ProcedureSideEffect::Reversible, &[])));
}

#[test]
fn permission_bounds_only_narrow() {
    let mut l = learned();
    let id = habit_of(&l).id().to_string();
    let perms = |m, kinds: &[&str]| ReplayPermissions {
        max_side_effect: m,
        allowed_executor_kinds: kinds.iter().map(|k| k.to_string()).collect(),
    };
    assert!(l.bound(
        &id,
        perms(
            ProcedureSideEffect::Mutating,
            &["GitHubAction", "Deployment"]
        )
    ));
    assert!(l.bound(
        &id,
        perms(ProcedureSideEffect::Reversible, &["GitHubAction"])
    ));
    assert!(!l.bound(&id, perms(ProcedureSideEffect::Mutating, &["GitHubAction"])));
    assert!(!l.bound(&id, perms(ProcedureSideEffect::Reversible, &[])));
    let p = habit_of(&l).permissions.unwrap();
    assert_eq!(p.max_side_effect, ProcedureSideEffect::Reversible);
    assert!(p.permits(ProcedureSideEffect::ReadOnly, "GitHubAction"));
    assert!(!p.permits(ProcedureSideEffect::Mutating, "GitHubAction"));
    assert!(!p.permits(ProcedureSideEffect::ReadOnly, "Deployment"));
}

fn step_habit(operation: &str, verified: usize, rejected: usize, version: usize) -> FormedHabit {
    FormedHabit {
        executor_kind: "GitHubAction".into(),
        operation: operation.into(),
        uses: 5,
        completed_uses: 5,
        verified_uses: verified,
        rejected_uses: rejected,
        last_used_at_epoch_millis: 2,
        strength: HabitStrength::Low,
        version,
        ..FormedHabit::default()
    }
}

#[test]
fn the_eligibility_matrix_each_false_condition_means_nothing_is_proposed() {
    let ok = ReplayLedgerState::default();
    assert!(eligible(&step_habit("github-action:ci.yml", 3, 0, 1), &ok));
    assert!(!eligible(&step_habit("github-action:ci.yml", 2, 0, 1), &ok));
    // A rejection alone no longer disqualifies: the count restarts.
    assert!(eligible(&step_habit("github-action:ci.yml", 3, 1, 1), &ok));
    // A new version is proposed like any other; the approval of continued use is per operation.
    assert!(eligible(&step_habit("github-action:ci.yml", 3, 0, 2), &ok));
    let mut distributed = step_habit("github-action:ci.yml", 3, 0, 1);
    distributed.executor_kind = "Distributed".into();
    assert!(!eligible(&distributed, &ok));
    let mut forming = step_habit("github-action:ci.yml", 3, 0, 1);
    forming.strength = HabitStrength::Forming;
    assert!(!eligible(&forming, &ok));
    let mut failing = step_habit("github-action:ci.yml", 3, 0, 1);
    failing.recent_failed_uses = 1;
    assert!(!eligible(&failing, &ok));
    // The keeper's bounds on the operation can forbid a mutating step.
    let mut bounded = ReplayLedgerState::default();
    bounded.operation_bounds.insert(
        "github-action:ci.yml".into(),
        ReplayPermissions {
            max_side_effect: ProcedureSideEffect::Reversible,
            allowed_executor_kinds: vec![],
        },
    );
    assert!(!eligible(
        &step_habit("github-action:ci.yml", 3, 0, 1),
        &bounded
    ));
}

#[test]
fn a_reference_names_an_operation_and_a_version() {
    assert_eq!(
        parse_ref("proc:github-action:ci.yml@2"),
        Some(("github-action:ci.yml".to_string(), 2))
    );
    assert_eq!(parse_ref("proc:nothing"), None);
    assert_eq!(parse_ref("proc:x@two"), None);
}

#[test]
fn continued_use_is_per_operation_and_survives_revocation_as_no_deletion() {
    let mut l = ledger();
    assert!(!l.is_continued_use_approved("deployment:staging"));
    l.approve_continued_use("deployment:staging");
    assert!(l.is_continued_use_approved("deployment:staging"));
    l.revoke_continued_use("deployment:staging");
    assert!(!l.is_continued_use_approved("deployment:staging"));
}
