//! Ported from `HabitReplayTest`, `ProcedureLifecycleTest` and `HabitStepReplayTest`.

use super::*;
use crate::habits::formation::{FormedHabit, HabitStrength};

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

fn ledger() -> HabitReplayLedger {
    HabitReplayLedger::open_in_memory(HabitFormationSettings::default()).unwrap()
}

fn learned() -> HabitReplayLedger {
    let mut l = ledger();
    runs().into_iter().for_each(|r| add(&mut l, r));
    l
}

fn add(l: &mut HabitReplayLedger, run: ReplaySourceRun) {
    l.record_source(run).unwrap();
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
    l.revoke(habit.id()).unwrap();
    assert!(!replays(&l, &q()));
    l.reinstate(habit.id()).unwrap();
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
fn a_decline_stops_replay_until_new_evidence_arrives_and_never_is_undone_for_good() {
    let mut l = learned();
    let id = habit_of(&l).id().to_string();
    l.decline(&id, "turned back", 1000).unwrap();
    assert!(!replays(&l, &q()));
    // Three accepted runs after the decline make it replay again, with no keeper act.
    fn later(l: &mut HabitReplayLedger, i: i64, n: &str, at: i64) {
        let mut r = run(i, n);
        r.at_epoch_millis = at;
        add(l, r);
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
    add(&mut l, run(4, "Kestrel v5.0.0"));
    let same = habit_of(&l);
    assert_eq!(same.version, 1);
    add(&mut l, run_with(5, "Plover v6.1.0", "Status update for Plover v6.1.0 - all checks passed and the team approved the rollout plan.".into()));
    let changed = habit_of(&l);
    assert_ne!(same.template.digest, changed.template.digest);
    assert_eq!(changed.version, 2);
    assert!(replays(&l, &q()));
}

#[test]
fn tokens_avoided_are_counted_per_replay() {
    let mut l = learned();
    let id = habit_of(&l).id().to_string();
    l.record_replay(&id, 140).unwrap();
    l.record_replay(&id, 140).unwrap();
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
    l.revoke(habit.id()).unwrap();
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
        add(l, run_with(10 + i as i64, n, format!("Status update for {n} - shipped, and the rollout is fully complete and verified by the whole team today.")));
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
    let kept = l.versions(h.id()).unwrap();
    assert_eq!(kept.iter().find(|r| r.version == 1).unwrap().template, v1);
}

#[test]
fn rollback_restores_an_old_template_as_a_new_version() {
    let mut l = learned();
    let v1 = habit_of(&l).template;
    regenerate(&mut l);
    let before = habit_of(&l).version;
    let id = habit_of(&l).id().to_string();
    assert!(l.rollback(&id, 1, 99).unwrap());
    let h = habit_of(&l);
    assert_eq!((h.template, h.version), (v1, before + 1));
    assert!(l
        .versions(&id)
        .unwrap()
        .iter()
        .any(|r| r.cause == ReplayVersionCause::RolledBack));
    assert!(!l.rollback(&id, 1000, 100).unwrap());
}

#[test]
fn a_decline_restarts_the_count_and_never_disqualifies_for_good() {
    let mut l = learned();
    let id = habit_of(&l).id().to_string();
    assert!(replays(&l, &q()));
    l.decline(&id, "turned back", 50).unwrap();
    // Declined: the three accepted runs from before do not count any more.
    let ReplayDecision::NotApplicable(reason) = decide(&l, true, &q()) else {
        panic!("replayed")
    };
    assert!(reason.contains("0 of 3"), "{reason}");
    assert_eq!(
        (habit_of(&l).status, habit_of(&l).declines),
        (ReplayStatus::Active, 1)
    );
    add(&mut l, run(60, "Kestrel v3.0.0"));
    add(&mut l, run(61, "Merlin v3.0.1"));
    assert!(!replays(&l, &q()));
    add(&mut l, run(62, "Swift v3.0.2"));
    assert!(replays(&l, &q()));
    // Nothing was erased: every source and the decline itself are still there.
    assert_eq!((l.source_count().unwrap(), habit_of(&l).declines), (6, 1));
}

#[test]
fn only_the_keeper_switches_a_text_habit_off_and_on() {
    let mut l = learned();
    let id = habit_of(&l).id().to_string();
    l.revoke(&id).unwrap();
    assert!(!replays(&l, &q()));
    add(&mut l, run(70, "Kestrel v3.0.0"));
    assert_eq!(habit_of(&l).status, ReplayStatus::Revoked);
    l.reinstate(&id).unwrap();
    assert!(replays(&l, &q()));
}

#[test]
fn the_formation_settings_are_honoured() {
    let mut l = HabitReplayLedger::open_in_memory(HabitFormationSettings::new(4, 0.40, 8).unwrap())
        .unwrap();
    runs().into_iter().for_each(|r| add(&mut l, r));
    assert!(l.state().habits.is_empty(), "three runs, four are needed");
    l.set_formation(HabitFormationSettings::new(3, 0.40, 8).unwrap());
    add(&mut l, run(3, "Kestrel v3.0.0"));
    assert_eq!(l.state().habits.len(), 1);
    // A stricter skeleton share refuses a template the default accepts, and the reason names that share.
    let ReplayGeneralization::Rejected(reason, detail) = generalizer::generalize(&runs(), 3, 1.0)
    else {
        panic!("a whole output cannot be the skeleton")
    };
    assert_eq!(reason, ReplayRejectionReason::SkeletonTooSmall);
    assert!(detail.contains("100%"), "{detail}");
    // The window chooses the runs a template is built from: the newest three say other words than the first three.
    let mut narrow =
        HabitReplayLedger::open_in_memory(HabitFormationSettings::new(3, 0.40, 3).unwrap())
            .unwrap();
    let mut wide = learned();
    runs().into_iter().for_each(|r| add(&mut narrow, r));
    for (i, n) in ["Kestrel v3.1.0", "Merlin v4.0.0", "Swift v5.0.0"]
        .iter()
        .enumerate()
    {
        let later = run_with(
            10 + i as i64,
            n,
            format!("Status update for {n} - shipped, and the rollout is complete and verified by the whole team today."),
        );
        add(&mut narrow, later.clone());
        add(&mut wide, later);
    }
    assert!(habit_of(&narrow)
        .template
        .parts
        .concat()
        .contains("shipped"));
    assert!(!habit_of(&wide).template.parts.concat().contains("shipped"));
    // Every run stays, whatever the window.
    assert_eq!(narrow.source_count().unwrap(), 6);
    assert!(
        HabitFormationSettings::new(1, 0.4, 8).is_err()
            && HabitFormationSettings::new(3, 0.01, 8).is_err()
            && HabitFormationSettings::new(3, 0.4, 2).is_err()
    );
}

fn perms(max: ProcedureSideEffect, kinds: Option<&[&str]>) -> ReplayPermissions {
    ReplayPermissions {
        max_side_effect: max,
        allowed_executor_kinds: kinds.map(|k| k.iter().map(|k| k.to_string()).collect()),
    }
}

#[test]
fn operation_bounds_only_narrow_and_refuse_an_exceeding_operation() {
    use ProcedureSideEffect::{Mutating, Privileged, Reversible};
    let mut l = learned();
    let op = "github-action:ci.yml";
    let mut bound = |p| l.bound_operation(op, p).unwrap();
    assert!(bound(perms(Privileged, Some(&["GitHubAction"]))));
    assert!(!bound(perms(
        Privileged,
        Some(&["GitHubAction", "Deployment"])
    )));
    // No restriction on the executor is wider than one.
    assert!(!bound(perms(Reversible, None)));
    let p = l.state().operation_bounds[op].clone();
    assert!(p.permits(Mutating, "GitHubAction"));
    assert!(!p.permits(Mutating, "Deployment"));
}

#[test]
fn permission_bounds_only_narrow() {
    use ProcedureSideEffect::{Mutating, ReadOnly, Reversible};
    let mut l = learned();
    let id = habit_of(&l).id().to_string();
    let mut bound = |p| l.bound(&id, p).unwrap();
    assert!(bound(perms(
        Mutating,
        Some(&["GitHubAction", "Deployment"])
    )));
    assert!(bound(perms(Reversible, Some(&["GitHubAction"]))));
    assert!(!bound(perms(Mutating, Some(&["GitHubAction"]))));
    assert!(!bound(perms(Reversible, None)));
    let p = habit_of(&l).permissions.unwrap();
    assert_eq!(p.max_side_effect, Reversible);
    assert!(p.permits(ReadOnly, "GitHubAction"));
    assert!(!p.permits(Mutating, "GitHubAction"));
    assert!(!p.permits(ReadOnly, "Deployment"));
}

#[test]
fn bounds_with_nothing_in_common_allow_nothing() {
    use ProcedureSideEffect::{Privileged, ReadOnly};
    let both = perms(Privileged, Some(&["GitHubAction"]))
        .narrowed_by(&perms(Privileged, Some(&["Deployment"])));
    assert_eq!(both.allowed_executor_kinds, Some(vec![]));
    assert!(!both.permits(ReadOnly, "GitHubAction"));
    assert!(!both.permits(ReadOnly, "Deployment"));
    // An empty list is the narrowest bound there is: it is accepted, and nothing widens it again.
    let mut l = ledger();
    let op = "github-action:ci.yml";
    assert!(l.bound_operation(op, perms(Privileged, Some(&[]))).unwrap());
    assert!(!eligible(&step_habit(op, 3, 0), l.state()));
    assert!(!l
        .bound_operation(op, perms(Privileged, Some(&["GitHubAction"])))
        .unwrap());
    // None is no restriction, also when it is read back.
    let read: ReplayPermissions = serde_json::from_str("{}").unwrap();
    assert!(read.permits(Privileged, "Deployment"));
}

fn step_habit(operation: &str, verified: usize, rejected: usize) -> FormedHabit {
    FormedHabit {
        executor_kind: "GitHubAction".into(),
        operation: operation.into(),
        uses: 5,
        completed_uses: 5,
        verified_uses: verified,
        rejected_uses: rejected,
        last_used_at_epoch_millis: 2,
        strength: HabitStrength::Low,
        ..FormedHabit::default()
    }
}

#[test]
fn the_eligibility_matrix_each_false_condition_means_nothing_is_proposed() {
    let ok = ReplayLedgerState::default();
    assert!(eligible(&step_habit("github-action:ci.yml", 3, 0), &ok));
    assert!(!eligible(&step_habit("github-action:ci.yml", 2, 0), &ok));
    // A rejection alone no longer disqualifies: the count restarts.
    assert!(eligible(&step_habit("github-action:ci.yml", 3, 1), &ok));
    let mut distributed = step_habit("github-action:ci.yml", 3, 0);
    distributed.executor_kind = "Distributed".into();
    assert!(!eligible(&distributed, &ok));
    let mut forming = step_habit("github-action:ci.yml", 3, 0);
    forming.strength = HabitStrength::Forming;
    assert!(!eligible(&forming, &ok));
    let mut failing = step_habit("github-action:ci.yml", 3, 0);
    failing.recent_failed_uses = 1;
    assert!(!eligible(&failing, &ok));
    // The keeper's bounds on the operation can forbid a mutating step.
    let mut bounded = ReplayLedgerState::default();
    bounded.operation_bounds.insert(
        "github-action:ci.yml".into(),
        ReplayPermissions {
            max_side_effect: ProcedureSideEffect::Reversible,
            allowed_executor_kinds: None,
        },
    );
    assert!(!eligible(
        &step_habit("github-action:ci.yml", 3, 0),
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
    assert!(!l.state().continued_use_approved("deployment:staging"));
    l.approve_continued_use("deployment:staging").unwrap();
    assert!(l.state().continued_use_approved("deployment:staging"));
    l.revoke_continued_use("deployment:staging").unwrap();
    assert!(!l.state().continued_use_approved("deployment:staging"));
}
