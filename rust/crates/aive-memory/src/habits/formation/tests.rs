//! Ported from `HabitFormationTest`, `HabitDeclineRestartsCountTest`, `HabitDeliberationTest` and
//! `HabitOverrideTest` (the Kotlin tests stay the parity oracle).

use super::*;
use crate::habits::offers;
use crate::habits::replay::{eligible, ReplayLedgerState};
use crate::habits::testkit::*;

fn form_one(traces: &[ProcedureTrace]) -> FormedHabit {
    let mut habits = form(traces, HabitSettings::default());
    assert_eq!(habits.len(), 1, "{habits:?}");
    habits.remove(0)
}

fn ok(habit: &FormedHabit) -> bool {
    eligible(habit, &ReplayLedgerState::default())
}

#[test]
fn a_habit_is_offered_at_three_uses_at_low_strength_and_not_before() {
    let two = form_one(&[receipt("a", 1, CI), receipt("b", 2, CI)]);
    assert_eq!(two.strength, HabitStrength::Forming);
    assert!(!two.offered());
    let three = form_one(&[
        receipt("a", 1, CI),
        receipt("b", 2, CI),
        receipt("c", 3, CI),
    ]);
    assert_eq!(three.uses, 3);
    assert_eq!(three.strength, HabitStrength::Low);
    assert!(three.offered());
    assert_eq!(
        (
            three.first_used_at_epoch_millis,
            three.last_used_at_epoch_millis
        ),
        (1, 3)
    );
    assert_eq!(HabitSettings::default().controlled_passes_to_consolidate, 3);
}

#[test]
fn one_execution_is_one_use_however_many_receipts_it_left() {
    let running =
        |run: &str, at: i64, phase: ProcedureTracePhase, outcome: ProcedureTraceOutcome| {
            with(receipt(run, at, CI), |t| {
                t.phase = phase;
                t.outcome = outcome;
            })
        };
    let habit = form_one(&[
        running(
            "a",
            1,
            ProcedureTracePhase::Dispatch,
            ProcedureTraceOutcome::Running,
        ),
        running(
            "a",
            2,
            ProcedureTracePhase::Reconcile,
            ProcedureTraceOutcome::Completed,
        ),
        running(
            "a",
            3,
            ProcedureTracePhase::Dispatch,
            ProcedureTraceOutcome::Completed,
        ),
        running(
            "b",
            4,
            ProcedureTracePhase::Dispatch,
            ProcedureTraceOutcome::Running,
        ),
    ]);
    // "b" only reported Running: not a finished use.
    assert_eq!(habit.uses, 1);
}

#[test]
fn failures_are_uses_and_counted_apart() {
    let habit = form_one(&[
        receipt("a", 1, CI),
        failed(receipt("b", 2, CI)),
        with(receipt("c", 3, CI), |t| {
            t.outcome = ProcedureTraceOutcome::Threw
        }),
    ]);
    assert_eq!(
        (habit.uses, habit.completed_uses, habit.failed_uses),
        (3, 1, 2)
    );
    assert!(habit.offered());
}

#[test]
fn recent_outcomes_look_at_the_newest_three_uses_only() {
    let habit = form_one(&[
        failed(receipt("a", 1, CI)),
        receipt("b", 2, CI),
        failed(receipt("c", 3, CI)),
        receipt("d", 4, CI),
        receipt("e", 5, CI),
    ]);
    assert_eq!(habit.recent_uses, RECENT);
    assert_eq!(habit.recent_failed_uses, 1);
    assert_eq!(habit.failed_uses, 2);
    assert_eq!(habit.unreviewed_uses(), 5);
}

#[test]
fn verification_receipts_count_apart_and_a_rejection_outweighs_an_approval() {
    use ProcedureTraceVerification::*;
    let habit = form_one(&[
        receipt("a", 1, CI),
        verification("a", 2, CI, Verified),
        receipt("b", 3, CI),
        verification("b", 4, CI, Rejected),
        receipt("c", 5, CI),
        verification("c", 6, CI, Verified),
        verification("c", 7, CI, Rejected),
        receipt("d", 8, CI),
    ]);
    assert_eq!(habit.uses, 4);
    // The rejection of "c" at 7 restarts the count: the approval of "a" is from before the last decline.
    assert_eq!(habit.verified_uses, 0);
    assert_eq!(habit.verified_uses_before_decline, 1);
    assert_eq!(habit.rejected_uses, 2);
}

#[test]
fn slots_keep_a_register_of_every_value_they_took_without_ranking_any_as_correct() {
    let habit = form_one(&[
        with(receipt("a", 1, CI), |t| t.slots = vec![slot("ref", "main")]),
        with(receipt("b", 2, CI), |t| t.slots = vec![slot("ref", "main")]),
        with(receipt("c", 3, CI), |t| t.slots = vec![slot("ref", "dev")]),
    ]);
    assert_eq!(habit.slots.len(), 1);
    let r = &habit.slots[0];
    assert_eq!(r.name, "ref");
    assert_eq!(
        r.values
            .iter()
            .map(|v| v.value.as_str())
            .collect::<Vec<_>>(),
        ["main", "dev"]
    );
    assert_eq!(r.values.iter().map(|v| v.count).collect::<Vec<_>>(), [2, 1]);
    assert_eq!(r.values.last().unwrap().last_seen_at_epoch_millis, 3);
}

#[test]
fn receipts_with_no_named_operation_form_nothing_and_frames_stay_apart() {
    assert!(form(
        &[with(receipt("a", 1, CI), |t| t.operation = None)],
        HabitSettings::default()
    )
    .is_empty());
    let habits = form(
        &[
            receipt("a", 1, CI),
            receipt("b", 2, CI),
            receipt("c", 3, CI),
            receipt("d", 4, "deployment:production"),
        ],
        HabitSettings::default(),
    );
    assert_eq!(
        habits
            .iter()
            .map(|h| h.operation.as_str())
            .collect::<Vec<_>>(),
        [CI, "deployment:production"]
    );
    assert_eq!(habits.iter().map(|h| h.uses).collect::<Vec<_>>(), [3, 1]);
}

fn approved(run: &str, at: i64) -> Vec<ProcedureTrace> {
    vec![
        receipt(run, at, CI),
        verification(run, at + 1, CI, ProcedureTraceVerification::Verified),
    ]
}

fn turned_back(run: &str, at: i64) -> Vec<ProcedureTrace> {
    vec![
        receipt(run, at, CI),
        verification(run, at + 1, CI, ProcedureTraceVerification::Rejected),
    ]
}

fn keeper_decline(run: &str, at: i64) -> ProcedureTrace {
    with(
        verification(run, at, CI, ProcedureTraceVerification::Rejected),
        |t| t.executor_kind = KEEPER_DECLINE_KIND.into(),
    )
}

fn stands(at: i64) -> ProcedureTrace {
    with(
        decision(at, CI, ProcedureDeliberationOutcome::Stands, None, None),
        |t| {
            t.workflow_id = format!("d{at}");
            t.task_run_id = format!("td{at}");
            t.attempt = 1;
            t.outcome = ProcedureTraceOutcome::Completed;
        },
    )
}

fn approvals(range: std::ops::RangeInclusive<i64>) -> Vec<ProcedureTrace> {
    range
        .flat_map(|i| approved(&format!("r{i}"), i * 10))
        .collect()
}

fn cat(parts: Vec<Vec<ProcedureTrace>>) -> Vec<ProcedureTrace> {
    parts.into_iter().flatten().collect()
}

#[test]
fn three_verified_uses_make_a_habit_eligible() {
    let h = form_one(&approvals(1..=3));
    assert_eq!(h.verified_uses, 3);
    assert_eq!(h.last_decline_at_epoch_millis, None);
    assert!(ok(&h));
    assert!(!ok(&form_one(&approvals(1..=2))));
}

#[test]
fn a_reviewer_turning_a_use_back_restarts_the_count_to_zero() {
    let h = form_one(&cat(vec![approvals(1..=3), turned_back("r4", 40)]));
    assert_eq!(
        (
            h.verified_uses,
            h.verified_uses_before_decline,
            h.rejected_uses
        ),
        (0, 3, 1)
    );
    assert_eq!(h.last_decline_at_epoch_millis, Some(41));
    assert!(!ok(&h));
}

#[test]
fn the_keeper_declining_the_approval_task_restarts_the_count_too() {
    let h = form_one(&cat(vec![
        approvals(1..=3),
        vec![keeper_decline("gate", 40)],
    ]));
    assert_eq!(
        (
            h.uses,
            h.verified_uses,
            h.verified_uses_before_decline,
            h.keeper_declines
        ),
        (3, 0, 3, 1)
    );
    assert!(!ok(&h));
}

#[test]
fn a_rejected_use_is_not_a_verified_use() {
    let h = form_one(&cat(vec![approvals(1..=2), turned_back("r3", 30)]));
    assert_eq!((h.verified_uses, h.uses), (0, 3));
}

#[test]
fn three_more_verified_uses_after_the_decline_make_it_eligible_again() {
    let before = cat(vec![
        approvals(1..=3),
        turned_back("r4", 40),
        vec![stands(45)],
    ]);
    let after = approvals(5..=7);
    let h = form_one(&cat(vec![before, after.clone()]));
    assert_eq!(
        (
            h.verified_uses,
            h.verified_uses_before_decline,
            h.rejected_uses
        ),
        (3, 3, 1)
    );
    assert!(ok(&h));
    // A keeper decline works the same way.
    assert!(ok(&form_one(&cat(vec![
        approvals(1..=3),
        vec![keeper_decline("gate", 40)],
        after
    ]))));
}

#[test]
fn a_decline_followed_by_fewer_than_three_keeps_it_ineligible() {
    let h = form_one(&cat(vec![
        approvals(1..=3),
        turned_back("r4", 40),
        approvals(5..=6),
    ]));
    assert_eq!(h.verified_uses, 2);
    assert!(!ok(&h));
}

#[test]
fn a_second_decline_restarts_again() {
    let h = form_one(&cat(vec![
        approvals(1..=3),
        turned_back("r4", 40),
        approvals(5..=7),
        vec![keeper_decline("gate", 80)],
    ]));
    assert_eq!((h.verified_uses, h.verified_uses_before_decline), (0, 6));
    assert!(!ok(&h));
}

#[test]
fn earlier_uses_and_declines_stay_visible_as_facts_without_judging_words() {
    let h = form_one(&cat(vec![
        approvals(1..=3),
        turned_back("r4", 40),
        vec![keeper_decline("gate", 50)],
        approved("r5", 60),
    ]));
    let text = offers::describe(&h, 100);
    assert!(
        text.contains("3 approved before the last decline and 1 since"),
        "{text}"
    );
    assert!(text.contains("1 turned back"), "{text}");
    assert!(text.contains("1 declined at its approval task"), "{text}");
    let judging =
        fancy_regex::Regex::new(r"(?i)\b(bad|unsafe|unreliable|disqualif|banned)").unwrap();
    assert!(!judging.is_match(&text).unwrap(), "{text}");
}

#[test]
fn the_behaviour_survives_a_reload_from_stored_receipts() {
    let traces = cat(vec![
        approvals(1..=3),
        turned_back("r4", 40),
        vec![stands(45)],
        approvals(5..=7),
    ]);
    let reloaded: Vec<ProcedureTrace> = traces
        .iter()
        .map(|t| ProcedureTrace::from_json(&t.to_json()).unwrap())
        .collect();
    assert_eq!(form_one(&traces), form_one(&reloaded));
    assert!(ok(&form_one(&reloaded)));
    let cut: Vec<ProcedureTrace> = reloaded
        .iter()
        .filter(|t| t.workflow_id != "r7")
        .cloned()
        .collect();
    assert!(!ok(&form_one(&cut)));
    // The pre-decline contrast survives the reload as history, with no decision needed.
    let no_decision: Vec<ProcedureTrace> = reloaded
        .iter()
        .filter(|t| t.deliberation.is_none())
        .cloned()
        .collect();
    let h = form_one(&no_decision);
    assert!(h.open_contrasts.is_empty());
    assert_eq!(h.contrasts_before_decline.len(), 1);
    assert!(ok(&h));
}

#[test]
fn reject_then_three_verified_uses_with_no_contrast_since_is_eligible() {
    let h = form_one(&cat(vec![
        approvals(1..=3),
        turned_back("r4", 40),
        approvals(5..=7),
    ]));
    assert_eq!(h.verified_uses, 3);
    assert!(h.open_contrasts.is_empty());
    assert_eq!(h.contrasts_before_decline.len(), 1);
    assert!(ok(&h));
    let text = offers::describe(&h, 1_000);
    assert!(
        text.contains("Contrast before the last decline (history, not open)"),
        "{text}"
    );
    assert!(!text.contains("Open contrast"), "{text}");
}

#[test]
fn a_contrast_formed_after_the_decline_blocks_until_a_stands_decision() {
    let failed_since = failed(receipt("r7", 70, CI));
    let base = |extra: Vec<ProcedureTrace>| {
        cat(vec![
            approvals(1..=3),
            turned_back("r4", 40),
            vec![failed_since.clone()],
            approvals(8..=10),
            extra,
        ])
    };
    let blocked = form_one(&base(vec![]));
    assert_eq!(
        (blocked.open_contrasts.len(), blocked.verified_uses),
        (1, 3)
    );
    assert!(!ok(&blocked));
    let answered = form_one(&base(vec![stands(200)]));
    assert!(answered.open_contrasts.is_empty());
    assert!(ok(&answered));
}

fn use_ref(run: &str, at: i64, failed_run: bool, reference: &str) -> ProcedureTrace {
    let t = with(receipt(run, at, CI), |t| {
        t.slots = vec![slot("ref", reference)]
    });
    if failed_run {
        failed(t)
    } else {
        t
    }
}

#[test]
fn the_same_values_both_completed_and_turned_back_is_a_contrast_but_different_values_are_only_variation(
) {
    let contrast = form_one(&[
        use_ref("a", 1, false, "main"),
        use_ref("b", 2, false, "main"),
        use_ref("c", 3, true, "main"),
    ]);
    assert_eq!(
        contrast.open_contrasts,
        vec![HabitContrast {
            signature: "ref=main".into(),
            completed: 2,
            turned_back: 1
        }]
    );
    let variation = form_one(&[use_ref("a", 1, false, "main"), use_ref("b", 2, true, "dev")]);
    assert!(variation.open_contrasts.is_empty());
    let rejected = form_one(&[
        use_ref("a", 1, false, "main"),
        use_ref("b", 2, false, "main"),
        with(
            verification("b", 2, CI, ProcedureTraceVerification::Rejected),
            |t| t.slots = vec![slot("ref", "main")],
        ),
    ]);
    // A rejection is itself a decline: a contrast among uses up to it is history, not open.
    assert!(rejected.open_contrasts.is_empty());
    assert_eq!(
        rejected.contrasts_before_decline,
        vec![HabitContrast {
            signature: "ref=main".into(),
            completed: 1,
            turned_back: 1
        }]
    );
}

#[test]
fn a_decision_that_the_habit_stands_answers_a_contrast_and_only_new_evidence_reopens_it() {
    let before = vec![
        use_ref("a", 1, false, "main"),
        use_ref("b", 2, false, "main"),
        use_ref("c", 3, true, "main"),
    ];
    let stand = decision(4, CI, ProcedureDeliberationOutcome::Stands, None, None);
    let answered = form_one(&cat(vec![before.clone(), vec![stand.clone()]]));
    assert!(answered.open_contrasts.is_empty());
    assert_eq!((answered.uses, answered.version), (3, 1));
    let reopened = form_one(&cat(vec![
        before,
        vec![stand, use_ref("d", 5, true, "main")],
    ]));
    assert_eq!(
        reopened.open_contrasts,
        vec![HabitContrast {
            signature: "ref=main".into(),
            completed: 2,
            turned_back: 2
        }]
    );
}

#[test]
fn a_superseding_decision_closes_the_version_and_the_new_one_starts_from_what_is_done_after() {
    let old = vec![
        use_ref("a", 1, false, "main"),
        use_ref("b", 2, false, "main"),
        use_ref("c", 3, true, "main"),
    ];
    let sup = decision(10, CI, ProcedureDeliberationOutcome::Superseded, None, None);
    let superseded = form_one(&cat(vec![old.clone(), vec![sup.clone()]]));
    assert_eq!(
        (superseded.version, superseded.earlier_uses, superseded.uses),
        (2, 3, 0)
    );
    assert!(!superseded.offered());
    assert!(superseded.open_contrasts.is_empty());
    // The alternative is just a new habit: offered again after three uses.
    let again = form_one(&cat(vec![
        old,
        vec![
            sup,
            use_ref("d", 11, false, "main"),
            use_ref("e", 12, false, "main"),
            use_ref("f", 13, false, "main"),
        ],
    ]));
    assert_eq!((again.uses, again.earlier_uses, again.version), (3, 3, 2));
    assert!(again.offered());
}

#[test]
fn a_decision_is_never_a_use_and_the_offer_states_contrasts_and_decisions_as_data() {
    let mut stand = decision(0, CI, ProcedureDeliberationOutcome::Stands, None, None);
    stand.deliberation = Some(
        ProcedureTraceDeliberation::new(
            ProcedureDeliberationOutcome::Stands,
            "qa-engineer",
            "It \"needs\" a\nclean tree.",
            None,
            None,
        )
        .unwrap(),
    );
    let uses = vec![
        use_ref("a", 1, false, "main"),
        use_ref("b", 2, false, "main"),
        use_ref("c", 3, true, "main"),
    ];
    let habit = form_one(&cat(vec![uses.clone(), vec![stand]]));
    assert_eq!(habit.uses, 3);
    let text = offers::render(
        &[offers::HabitOffer {
            habit: &habit,
            matched_cues: vec!["ci".into()],
        }],
        5,
    )
    .unwrap();
    assert!(text.contains("Open contrast: with ref=main, it has completed 2 times and been failed or turned back 1 time."), "{text}");
    assert!(
        text.contains("Latest decision (stands, qa-engineer): \"It 'needs' a clean tree.\""),
        "{text}"
    );
    assert!(!text.contains("No decision about it has been written."));
    let undecided = form_one(&uses);
    let bare = offers::render(
        &[offers::HabitOffer {
            habit: &undecided,
            matched_cues: vec!["ci".into()],
        }],
        5,
    )
    .unwrap();
    assert!(bare.contains("No decision about it has been written."));
}

const NEW: &str = "github-action:ci-v2.yml";

fn over(at: i64, alternative_operation: Option<&str>) -> ProcedureTrace {
    decision(
        at,
        CI,
        ProcedureDeliberationOutcome::Overrides,
        Some("Use the v2 job."),
        alternative_operation,
    )
}

fn old_uses() -> Vec<ProcedureTrace> {
    vec![
        receipt("a", 1, CI),
        receipt("b", 2, CI),
        receipt("c", 3, CI),
    ]
}

fn habit_for(traces: Vec<ProcedureTrace>, operation: &str) -> FormedHabit {
    form(&traces, HabitSettings::default())
        .into_iter()
        .find(|h| h.operation == operation)
        .unwrap()
}

#[test]
fn an_override_is_required_to_name_its_alternative_and_only_an_override_may() {
    assert!(ProcedureTraceDeliberation::new(
        ProcedureDeliberationOutcome::Overrides,
        "keeper",
        "No.",
        None,
        None
    )
    .is_err());
    assert!(ProcedureTraceDeliberation::new(
        ProcedureDeliberationOutcome::Overrides,
        "keeper",
        "No.",
        Some("Use v2."),
        Some("Not A Name")
    )
    .is_err());
    assert!(ProcedureTraceDeliberation::new(
        ProcedureDeliberationOutcome::Stands,
        "keeper",
        "No.",
        Some("Use v2."),
        None
    )
    .is_err());
}

#[test]
fn the_alternatives_uses_are_the_controlled_passes_and_three_of_them_retire_the_override() {
    let start = habit_for(cat(vec![old_uses(), vec![over(10, Some(NEW))]]), CI);
    let o = start.habit_override.clone().unwrap();
    assert_eq!((o.uses_since, o.alternative_uses), (0, Some(0)));
    assert!(start.active_override().is_some());
    // The habit is not hidden or blocked by its override.
    assert!(start.offered());
    let two = habit_for(
        cat(vec![
            old_uses(),
            vec![
                over(10, Some(NEW)),
                receipt("d", 11, NEW),
                receipt("e", 12, NEW),
                receipt("f", 13, CI),
            ],
        ]),
        CI,
    );
    assert_eq!(
        two.habit_override.as_ref().unwrap().alternative_uses,
        Some(2)
    );
    assert_eq!(two.habit_override.as_ref().unwrap().uses_since, 1);
    assert!(two.active_override().is_some());
    let three = vec![
        over(10, Some(NEW)),
        receipt("d", 11, NEW),
        receipt("e", 12, NEW),
        receipt("g", 13, NEW),
    ];
    let h = habit_for(cat(vec![old_uses(), three.clone()]), CI);
    assert_eq!(h.habit_override.as_ref().unwrap().alternative_uses, Some(3));
    assert!(h.habit_override.as_ref().unwrap().retired);
    assert!(h.active_override().is_none());
    // The alternative is now an ordinary habit of its own.
    assert!(habit_for(cat(vec![old_uses(), three]), NEW).offered());
}

#[test]
fn passes_before_the_override_do_not_count_and_without_a_named_alternative_nothing_retires_it() {
    let before = habit_for(
        cat(vec![
            old_uses(),
            vec![
                receipt("x", 5, NEW),
                receipt("y", 6, NEW),
                receipt("z", 7, NEW),
                over(10, Some(NEW)),
            ],
        ]),
        CI,
    );
    assert_eq!(
        before.habit_override.as_ref().unwrap().alternative_uses,
        Some(0)
    );
    assert!(!before.habit_override.as_ref().unwrap().retired);
    let unnamed = habit_for(
        cat(vec![
            old_uses(),
            vec![
                over(10, None),
                receipt("d", 11, NEW),
                receipt("e", 12, NEW),
                receipt("g", 13, NEW),
            ],
        ]),
        CI,
    );
    assert_eq!(
        unnamed.habit_override.as_ref().unwrap().alternative_uses,
        None
    );
    assert!(!unnamed.habit_override.as_ref().unwrap().retired);
}

#[test]
fn a_superseding_decision_after_an_override_ends_it_with_the_version() {
    let h = habit_for(
        cat(vec![
            old_uses(),
            vec![
                over(10, Some(NEW)),
                decision(20, CI, ProcedureDeliberationOutcome::Superseded, None, None),
            ],
        ]),
        CI,
    );
    assert!(h.habit_override.is_none());
    assert_eq!(h.version, 2);
}

#[test]
fn an_active_override_is_shown_where_the_cue_appears_even_before_the_habit_is_offered() {
    let forming = habit_for(vec![receipt("a", 1, CI), over(10, Some(NEW))], CI);
    assert!(!forming.offered());
    let habits = [forming];
    let selected = offers::select(&habits, "run CI");
    assert_eq!(
        selected
            .iter()
            .map(|o| o.habit.operation.as_str())
            .collect::<Vec<_>>(),
        [CI]
    );
    let plain = [habit_for(vec![receipt("a", 1, CI)], CI)];
    assert!(offers::select(&plain, "run CI").is_empty());
}

#[test]
fn the_offer_states_the_override_and_its_passes_as_data_and_never_hides_the_habit() {
    let h = habit_for(
        cat(vec![
            old_uses(),
            vec![
                over(10, Some(NEW)),
                receipt("d", 11, NEW),
                receipt("e", 12, CI),
            ],
        ]),
        CI,
    );
    let text = offers::render(
        &[offers::HabitOffer {
            habit: &h,
            matched_cues: vec!["ci".into()],
        }],
        20,
    )
    .unwrap();
    assert!(text.contains(&format!("{CI}: used 4 times")), "{text}");
    assert!(
        text.contains(
            "Override by keeper: \"It deploys to the wrong stage.\" Instead: \"Use the v2 job.\"."
        ),
        "{text}"
    );
    assert!(text.contains(&format!("Since it was written this habit has been used 1 time and {NEW} 1 time (it becomes a habit of its own at 3 uses).")), "{text}");
    let retired = habit_for(
        cat(vec![
            old_uses(),
            vec![
                over(10, Some(NEW)),
                receipt("d", 11, NEW),
                receipt("e", 12, NEW),
                receipt("g", 13, NEW),
            ],
        ]),
        CI,
    );
    let gone = offers::render(
        &[offers::HabitOffer {
            habit: &retired,
            matched_cues: vec!["ci".into()],
        }],
        20,
    )
    .unwrap();
    assert!(gone.contains(&format!("Earlier override by keeper (retired: its alternative {NEW} has been used 3 times and is a habit of its own)")), "{gone}");
    assert!(!gone.contains("Instead:"));
}
