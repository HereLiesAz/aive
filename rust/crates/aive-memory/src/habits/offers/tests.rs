//! Ported from `HabitOffersTest`.

use super::*;
use crate::habits::formation::*;
use crate::habits::trace::*;

const DAY: i64 = 86_400_000;

fn habit(
    operation: &str,
    uses: usize,
    failed: usize,
    verified: usize,
    recent_failed: usize,
) -> FormedHabit {
    FormedHabit {
        executor_kind: "GitHubAction".into(),
        operation: operation.into(),
        uses,
        completed_uses: uses - failed,
        failed_uses: failed,
        verified_uses: verified,
        rejected_uses: 0,
        last_used_at_epoch_millis: 10 * DAY,
        strength: if uses >= 3 {
            HabitStrength::Low
        } else {
            HabitStrength::Forming
        },
        recent_uses: uses.min(3),
        recent_failed_uses: recent_failed,
        ..FormedHabit::default()
    }
}

fn plain(operation: &str) -> FormedHabit {
    habit(operation, 5, 1, 3, 1)
}

fn ops(offers: &[HabitOffer<'_>]) -> Vec<String> {
    offers.iter().map(|o| o.habit.operation.clone()).collect()
}

#[test]
fn a_habit_is_offered_only_when_the_task_names_its_operation_and_it_has_been_used_three_times() {
    let habits = [
        plain("github-action:ci.yml"),
        plain("github-action:release.yml"),
        habit("deployment:staging", 2, 1, 3, 1),
    ];
    let offers = select(&habits, "Run CI on the main branch and staging");
    assert_eq!(ops(&offers), ["github-action:ci.yml"]);
    assert_eq!(offers[0].matched_cues, ["ci"]);
    // Generic words and slot values never match on their own.
    assert!(select(&habits[..1], "Use the github action workflow on main").is_empty());
}

#[test]
fn the_best_matches_come_first_and_every_match_is_offered() {
    let habits = [
        habit("repository:merge", 9, 1, 3, 1),
        habit("repository:rebase", 4, 1, 3, 1),
        habit("repository:squash", 6, 1, 3, 1),
        habit("repository:merge-queue", 3, 1, 3, 1),
    ];
    let offers = select(&habits, "merge the queue then rebase and squash");
    // merge-queue matches two words, so it leads; the rest follow by use.
    assert_eq!(
        ops(&offers),
        [
            "repository:merge-queue",
            "repository:merge",
            "repository:squash",
            "repository:rebase"
        ]
    );
}

#[test]
fn the_rendered_offer_states_counts_and_facts_and_never_tells_the_reader_what_to_do() {
    let mut h = plain("github-action:ci.yml");
    h.slots = vec![HabitSlot {
        name: "ref".into(),
        kind: ProcedureParameterType::Identifier,
        values: vec![
            HabitSlotValue {
                value: "main".into(),
                count: 4,
                first_seen_at_epoch_millis: 0,
                last_seen_at_epoch_millis: 10 * DAY,
            },
            HabitSlotValue {
                value: "dev".into(),
                count: 1,
                first_seen_at_epoch_millis: 0,
                last_seen_at_epoch_millis: 5 * DAY,
            },
        ],
    }];
    let text = render(
        &[HabitOffer {
            habit: &h,
            matched_cues: vec!["ci".into()],
        }],
        12 * DAY,
    )
    .unwrap();
    for needle in [
        "used 5 times (4 completed, 1 failed)",
        "3 approved, 0 turned back, 2 not reviewed",
        "Newest 3 uses: 1 failed",
        "Last used 2 days ago",
        "Strength: low",
        "ref has been main (4), dev (1)",
        "nothing here runs",
    ] {
        assert!(text.contains(needle), "{needle} in {text}");
    }
    for word in [
        "should",
        "must",
        "recommend",
        "best",
        "avoid",
        "good",
        "bad",
        "wrong",
        "correct",
    ] {
        let re = fancy_regex::Regex::new(&format!(r"(?i)\b{word}\b")).unwrap();
        assert!(!re.is_match(&text).unwrap(), "{word}");
    }
    assert!(render(&[], 0).is_none());
}

#[test]
fn what_does_not_fit_the_prompt_is_counted_and_named() {
    let made: Vec<FormedHabit> = (1..=12)
        .map(|i| {
            let mut h = plain(&format!("github-action:job{i}.yml"));
            h.slots = vec![HabitSlot {
                name: "note".into(),
                kind: ProcedureParameterType::Identifier,
                values: (1..=20)
                    .map(|v| HabitSlotValue {
                        value: format!("v{i}{v}"),
                        count: 1,
                        first_seen_at_epoch_millis: 0,
                        last_seen_at_epoch_millis: 0,
                    })
                    .collect(),
            }];
            h
        })
        .collect();
    let offers = |n: usize| -> Vec<HabitOffer<'_>> {
        made[..n]
            .iter()
            .map(|h| HabitOffer {
                habit: h,
                matched_cues: vec!["job".into()],
            })
            .collect()
    };
    let text = render(&offers(12), 0).unwrap();
    assert!(crate::habits::kotlin::len_utf16(&text) <= MAX_CHARS);
    let shown = text.matches("used 5 times").count();
    assert!((1..12).contains(&shown), "{shown}");
    assert!(
        text.contains(&format!(
            "Not shown here for length, {} more: proc:github-action:job{}.yml@1",
            12 - shown,
            shown + 1
        )),
        "{text}"
    );
    // Every value a shown habit took is in its entry, and one that fits says nothing about length.
    let one = render(&offers(1), 0).unwrap();
    assert!(one.contains("v120 (1)"), "{one}");
    assert!(!one.contains("Not shown"));
}

#[test]
fn flags_are_counted_by_source_and_quoted_as_data_with_their_author_and_taint() {
    let mut flagged = plain("github-action:ci.yml");
    flagged.flags = HabitFlags {
        used: 0,
        handled: 2,
        keeper: 1,
        newest: vec![
            ProcedureTraceFlag::new(
                ProcedureFlagSource::Handled,
                "qa-engineer",
                "The build assumed a \"clean\" tree.\nTwice.",
                true,
            )
            .unwrap(),
            ProcedureTraceFlag::new(
                ProcedureFlagSource::Keeper,
                "keeper",
                "It deploys to the wrong stage.",
                false,
            )
            .unwrap(),
        ],
    };
    let text = render(
        &[HabitOffer {
            habit: &flagged,
            matched_cues: vec!["ci".into()],
        }],
        12 * DAY,
    )
    .unwrap();
    assert!(
        text.contains(
            "Flags: 0 by models that used it, 2 by models that handled its results, 1 by the user."
        ),
        "{text}"
    );
    assert!(text.contains("\"The build assumed a 'clean' tree. Twice.\" (handled, qa-engineer, written with untrusted content in view)"), "{text}");
    assert!(
        text.contains("\"It deploys to the wrong stage.\" (keeper, keeper)"),
        "{text}"
    );
    let none = plain("github-action:ci.yml");
    assert!(render(
        &[HabitOffer {
            habit: &none,
            matched_cues: vec!["ci".into()]
        }],
        12 * DAY
    )
    .unwrap()
    .contains("Flags: none yet."));
}

#[test]
fn sequences_are_offered_by_their_first_step_and_the_order_is_observed_not_a_dependency() {
    let seq = crate::habits::sequences::FormedSequence {
        operations: vec![
            "github-action:ci.yml".into(),
            "deployment:production".into(),
        ],
        runs: 3,
        clean_runs: 3,
        last_seen_at_epoch_millis: 10 * DAY,
        offered: true,
    };
    let seqs = [seq];
    let text = offer_text(&[], &seqs, "please run CI again", 20 * DAY).unwrap();
    assert!(text.contains("(the order is observed, not a dependency)"));
    assert!(text.contains("- github-action:ci.yml, then deployment:production: in 3 runs, 3 of them with every step clean. Last seen 10 days ago."), "{text}");
    assert!(offer_text(&[], &seqs, "write the release notes", 20 * DAY).is_none());
}

#[test]
fn the_stats_are_counts_only() {
    let mut a = plain("github-action:ci.yml");
    a.open_contrasts = vec![HabitContrast {
        signature: "ref=main".into(),
        completed: 1,
        turned_back: 1,
    }];
    let mut b = habit("deployment:x", 2, 0, 0, 0);
    b.habit_override = Some(HabitOverride {
        author: "keeper".into(),
        text: "Wrong stage.".into(),
        alternative: "Use v2.".into(),
        alternative_operation: None,
        at_epoch_millis: 1,
        uses_since: 0,
        alternative_uses: None,
        alternative_completed_uses: None,
    });
    let s = stats(&[a, b], &[]);
    assert_eq!(
        (
            s.habits,
            s.offered,
            s.uses,
            s.failed_uses,
            s.open_contrasts_unanswered,
            s.overrides
        ),
        (2, 1, 7, 1, 1, 1)
    );
}
