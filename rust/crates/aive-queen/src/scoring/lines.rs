//! The lines written from the keeper's taps (a plan, a suggestion, a verdict) and the scores as the planner reads them.

use indexmap::IndexMap;
use serde::Deserialize;

use super::values::{self, ScoreValue, Sizes};
use super::{cut, Area, Batch, Entry, Signal, State};
use crate::{read, write};

/// Ids as they go into a line and so into a prompt: one line, bounded.
pub(crate) fn word(text: &str) -> String {
    cut(text, 60)
        .chars()
        .map(|c| if c.is_control() { ' ' } else { c })
        .collect()
}

/// The key of the plan line that makes a run the queen's.
pub(crate) fn plan_key(run_id: &str) -> String {
    format!("plan:{run_id}")
}

/// The key of the keeper's first verdict on a run; each change of mind adds its number.
fn verdict_key(run_id: &str) -> String {
    format!("verdict:{run_id}")
}

const DECLINED: &str = "declined:";

/// The id made up for a plan that was declined and so never ran; `objective_hash` is the app's hash of its objective.
fn declined_run_id(objective_hash: i32, at_epoch_millis: i64) -> String {
    format!("{DECLINED}{at_epoch_millis}:{objective_hash}")
}

/// How the keeper took a plan.
#[derive(Debug, Clone, Copy, Deserialize)]
pub(crate) enum PlanDecision {
    StartedAsWritten,
    Edited,
    Declined,
    Unreviewed,
}

impl PlanDecision {
    fn words(self) -> &'static str {
        match self {
            Self::StartedAsWritten => "plan started as written",
            Self::Edited => "plan started after you asked for another size",
            Self::Declined => "plan declined",
            Self::Unreviewed => "plan started with no keeper decision",
        }
    }

    /// What it is worth; `None` for nothing.
    fn value(self) -> Option<ScoreValue> {
        match self {
            Self::StartedAsWritten => Some(ScoreValue::PlanStartedAsWritten),
            Self::Edited => Some(ScoreValue::PlanEdited),
            Self::Declined => Some(ScoreValue::PlanDeclined),
            Self::Unreviewed => None,
        }
    }
}

/// The line for a plan of `steps` steps.
fn plan_entry(
    decision: PlanDecision,
    steps: i64,
    run_id: &str,
    at: i64,
    sizes: &Sizes,
    version: i64,
) -> Entry {
    let reason = format!(
        "{} (a plan of {steps} step{})",
        decision.words(),
        if steps == 1 { "" } else { "s" }
    );
    let points = decision
        .value()
        .map_or(0, |value| values::points(sizes, value));
    Entry {
        key: Some(plan_key(run_id)),
        values_version: version,
        ..Entry::new(
            run_id,
            Area::Plan,
            Signal::PlanDecision,
            points,
            at,
            run_id,
            reason,
        )
    }
}

/// A plan's line, after letting the tuning rule move the values on: a plan is where a new set of values takes hold, by
/// when the keeper has had the chance to give a verdict on the run before.
pub(crate) fn plan_batch(
    state: &State,
    decision: PlanDecision,
    steps: i64,
    run_id: &str,
    at: i64,
) -> Batch {
    let epoch = values::next_epoch(state);
    let version = values::version_now(state) + i64::from(epoch.is_some());
    let sizes = match &epoch {
        Some(new) => new.sizes.clone(),
        None => values::sizes_of(state, version),
    };
    Batch {
        scores: vec![plan_entry(decision, steps, run_id, at, &sizes, version)],
        epoch,
        ..Batch::default()
    }
}

/// One verdict of the keeper's as a line records it, oldest first in a list.
#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Verdict {
    pub(crate) run_id: String,
    pub(crate) approved: bool,
}

/// The swarms whose latest verdict calls the result poor.
pub(crate) fn judged_poor(verdicts: &[Verdict]) -> Vec<&str> {
    let latest: IndexMap<&str, bool> = verdicts
        .iter()
        .map(|verdict| (verdict.run_id.as_str(), verdict.approved))
        .collect();
    latest
        .into_iter()
        .filter(|(_, approved)| !approved)
        .map(|(run_id, _)| run_id)
        .collect()
}

/// The keeper's verdict that stands on `run_id`: the latest one given, `None` when there is none.
pub(crate) fn verdict_on(verdicts: &[Verdict], run_id: &str) -> Option<bool> {
    verdicts
        .iter()
        .rfind(|verdict| verdict.run_id == run_id)
        .map(|verdict| verdict.approved)
}

/// The keeper's verdict on an ended run, given or changed. Lines are only appended: the latest stands, the earlier ones
/// are kept, and the same answer again adds nothing. It is worth points to the queen on a run she planned and nothing on
/// any other, and what each line adds makes the run's verdict lines come to what the latest verdict is worth.
pub(crate) fn verdict_batch(state: &State, run_id: &str, approved: bool, at: i64) -> Batch {
    let before = state
        .scores
        .iter()
        .rev()
        .filter(|line| line.run_id == run_id)
        .find_map(|line| line.approved);
    if before == Some(approved) {
        return Batch::default();
    }
    let plan = plan_key(run_id);
    let hers = state
        .scores
        .iter()
        .any(|line| line.key.as_deref() == Some(plan.as_str()));
    let given: Vec<&Entry> = state
        .scores
        .iter()
        .filter(|line| line.run_id == run_id && line.signal == Signal::KeeperVerdict)
        .collect();
    let version = values::version_for(state, run_id);
    let worth = if hers {
        values::points(&values::sizes_of(state, version), ScoreValue::KeeperVerdict)
            * if approved { 1 } else { -1 }
    } else {
        0
    };
    let verb = if approved { "approved" } else { "rejected" };
    let reason = if before.is_none() {
        format!("the keeper {verb} the result")
    } else {
        format!("the keeper changed their mind and {verb} the result")
    };
    let key = if given.is_empty() {
        verdict_key(run_id)
    } else {
        format!("{}:{}", verdict_key(run_id), given.len())
    };
    let entry = Entry {
        key: Some(key),
        corrects_id: given.last().map(|line| line.id.clone()),
        values_version: version,
        approved: Some(approved),
        ..Entry::new(
            run_id,
            Area::RunEnd,
            Signal::KeeperVerdict,
            worth - given.iter().map(|line| line.points).sum::<i64>(),
            at,
            run_id,
            reason,
        )
    };
    Batch {
        scores: vec![entry],
        ..Batch::default()
    }
}

/// The keeper's Go ahead or No thanks on the queen's suggestion.
#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Suggestion {
    proposal_id: String,
    run_id: String,
    action: String,
    target: String,
    taken: bool,
    at_epoch_millis: i64,
}

fn suggestion_entry(ask: &Suggestion, sizes: &Sizes, version: i64) -> Entry {
    let answer = if ask.taken { "taken" } else { "declined" };
    let value = if ask.taken {
        ScoreValue::SuggestionTaken
    } else {
        ScoreValue::SuggestionDeclined
    };
    Entry {
        key: Some(format!("suggestion:{}:{answer}", ask.proposal_id)),
        values_version: version,
        ..Entry::new(
            &ask.run_id,
            Area::Suggestion,
            Signal::SuggestionDecision,
            values::points(sizes, value),
            ask.at_epoch_millis,
            &ask.proposal_id,
            format!(
                "suggestion {answer}: {} on {}",
                word(&ask.action),
                word(&ask.target)
            ),
        )
    }
}

/// The most runs shown to the planner, and the most lines shown of each. The ledger keeps everything.
const BREAKDOWN_RUNS: usize = 8;
const BREAKDOWN_LINES_PER_RUN: usize = 40;

fn signed(points: i64) -> String {
    if points > 0 {
        format!("+{points}")
    } else {
        points.to_string()
    }
}

/// The queen's scores as her planning packet carries them: one entry per run (or declined plan), oldest first, with its
/// total and every line's points, what it was for and the choice it came from.
fn planning_breakdown(scores: &[Entry]) -> Vec<String> {
    let mut runs: IndexMap<&str, Vec<&Entry>> = IndexMap::new();
    for line in scores {
        runs.entry(&line.run_id).or_default().push(line);
    }
    // A run she did not plan that the keeper judged holds only that verdict, which says nothing of her.
    let mut shown: Vec<(&str, Vec<&Entry>)> = runs
        .into_iter()
        .filter(|(_, lines)| {
            lines
                .iter()
                .any(|line| line.signal != Signal::KeeperVerdict || line.points != 0)
        })
        .collect();
    shown.sort_by_key(|(_, lines)| lines.iter().map(|line| line.at_epoch_millis).max());
    shown
        .into_iter()
        .rev()
        .take(BREAKDOWN_RUNS)
        .rev()
        .map(|(run_id, group)| {
            let total: i64 = group.iter().map(|line| line.points).sum();
            let name = if run_id.starts_with(DECLINED) {
                "a plan that never ran".to_owned()
            } else {
                format!("run {run_id}")
            };
            let left = group.len().saturating_sub(BREAKDOWN_LINES_PER_RUN);
            // What was believed of it is said, so an old good opinion is not carried on.
            let reversed = group.iter().rev().find_map(|line| line.approved) == Some(false)
                && group
                    .iter()
                    .any(|line| line.area == Area::RunEnd && line.finished == Some(true));
            let standing = if reversed {
                " (it finished and was believed good; the keeper has since judged it poor)"
            } else {
                ""
            };
            let earlier = if left > 0 {
                format!("({left} earlier lines) ")
            } else {
                String::new()
            };
            let lines: Vec<String> = group[left..]
                .iter()
                .map(|line| {
                    format!(
                        "{} {}{}",
                        signed(line.points),
                        if line.corrects_id.is_some() {
                            "correction, "
                        } else {
                            ""
                        },
                        line.reason
                    )
                })
                .collect();
            format!(
                "{name}, total {}{standing}: {earlier}{}",
                signed(total),
                lines.join("; ")
            )
        })
        .collect()
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Plan {
    decision: PlanDecision,
    steps: i64,
    run_id: String,
    at_epoch_millis: i64,
    sizes: Sizes,
    version: i64,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct PlanBatch {
    state: State,
    decision: PlanDecision,
    steps: i64,
    run_id: String,
    at_epoch_millis: i64,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct VerdictOn {
    verdicts: Vec<Verdict>,
    run_id: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct VerdictBatch {
    state: State,
    run_id: String,
    approved: bool,
    at_epoch_millis: i64,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct DeclinedRun {
    objective_hash: i32,
    at_epoch_millis: i64,
}

#[derive(Deserialize)]
struct SuggestionLine {
    suggestion: Suggestion,
    sizes: Sizes,
    version: i64,
}

#[derive(Deserialize)]
struct SuggestionBatch {
    state: State,
    suggestion: Suggestion,
}

pub(super) fn call(op: &str, json: &str) -> Option<Result<String, String>> {
    Some(match op {
        "word" => read::<String>(json).and_then(|text| write(&word(&text))),
        "planKey" => read::<String>(json).and_then(|run_id| write(&plan_key(&run_id))),
        "declinedRunId" => read::<DeclinedRun>(json)
            .and_then(|ask| write(&declined_run_id(ask.objective_hash, ask.at_epoch_millis))),
        "plan" => read::<Plan>(json).and_then(|ask| {
            write(&plan_entry(
                ask.decision,
                ask.steps,
                &ask.run_id,
                ask.at_epoch_millis,
                &ask.sizes,
                ask.version,
            ))
        }),
        "planBatch" => read::<PlanBatch>(json).and_then(|ask| {
            write(&plan_batch(
                &ask.state,
                ask.decision,
                ask.steps,
                &ask.run_id,
                ask.at_epoch_millis,
            ))
        }),
        "judgedPoor" => {
            read::<Vec<Verdict>>(json).and_then(|verdicts| write(&judged_poor(&verdicts)))
        }
        "verdictOn" => {
            read::<VerdictOn>(json).and_then(|ask| write(&verdict_on(&ask.verdicts, &ask.run_id)))
        }
        "verdictBatch" => read::<VerdictBatch>(json).and_then(|ask| {
            write(&verdict_batch(
                &ask.state,
                &ask.run_id,
                ask.approved,
                ask.at_epoch_millis,
            ))
        }),
        "suggestion" => read::<SuggestionLine>(json)
            .and_then(|ask| write(&suggestion_entry(&ask.suggestion, &ask.sizes, ask.version))),
        "suggestionBatch" => read::<SuggestionBatch>(json).and_then(|ask| {
            // A suggestion's line, at the values of the run it was made in.
            let version = values::version_for(&ask.state, &ask.suggestion.run_id);
            let sizes = values::sizes_of(&ask.state, version);
            write(&Batch {
                scores: vec![suggestion_entry(&ask.suggestion, &sizes, version)],
                ..Batch::default()
            })
        }),
        "planningBreakdown" => {
            read::<Vec<Entry>>(json).and_then(|scores| write(&planning_breakdown(&scores)))
        }
        _ => return None,
    })
}

#[cfg(test)]
mod tests {
    use super::super::values::tests::add;
    use super::*;

    fn plan() -> Entry {
        plan_entry(
            PlanDecision::StartedAsWritten,
            2,
            "run-1",
            1,
            &Sizes::new(),
            0,
        )
    }

    fn planned() -> State {
        State {
            scores: vec![plan()],
            ..State::default()
        }
    }

    #[test]
    fn the_breakdown_gives_each_run_its_total_and_its_choices() {
        let declined = plan_entry(
            PlanDecision::Declined,
            3,
            &declined_run_id(120, 0),
            0,
            &Sizes::new(),
            0,
        );
        let taken = suggestion_entry(
            &Suggestion {
                proposal_id: "p1".into(),
                run_id: "run-1".into(),
                action: "Rest".into(),
                target: "run".into(),
                taken: true,
                at_epoch_millis: 2,
            },
            &Sizes::new(),
            0,
        );
        let breakdown = planning_breakdown(&[declined, plan(), taken]);
        assert_eq!(breakdown.len(), 2);
        assert!(breakdown[0].starts_with("a plan that never ran, total -2:"));
        assert!(breakdown[1].starts_with("run run-1, total +4:"));
        assert!(breakdown[1].contains("Rest on run"));
    }

    #[test]
    fn the_keepers_verdict_can_be_changed() {
        let mut state = planned();
        let judge = |state: &mut State, approved: bool, at: i64| {
            let batch = verdict_batch(state, "run-1", approved, at);
            add(state, batch)
        };
        let first = judge(&mut state, true, 200).remove(0);
        assert_eq!(first.points, 4);
        assert_eq!(first.signal, Signal::KeeperVerdict);
        assert_eq!(judge(&mut state, true, 201), Vec::new());
        let changed = judge(&mut state, false, 202).remove(0);
        assert_eq!(changed.points, -8);
        assert_eq!(changed.corrects_id, Some(first.id));
        assert_eq!(judge(&mut state, true, 203)[0].points, 8);
    }

    #[test]
    fn a_run_she_did_not_plan_takes_a_verdict_worth_nothing_to_her() {
        let mut state = State::default();
        let batch = verdict_batch(&state, "run-1", false, 1);
        let given = add(&mut state, batch);
        assert_eq!(given[0].points, 0);
        assert_eq!(planning_breakdown(&state.scores), Vec::<String>::new());
    }

    #[test]
    fn she_is_told_that_a_good_result_was_reversed() {
        let mut state = planned();
        let mut end = Entry::new(
            "run-1",
            Area::RunEnd,
            Signal::RunOutcome,
            5,
            100,
            "run-1",
            "run finished".into(),
        );
        end.finished = Some(true);
        state.scores.push(end);
        let batch = verdict_batch(&state, "run-1", false, 200);
        add(&mut state, batch);
        assert!(planning_breakdown(&state.scores)[0].contains("since judged it poor"));
        let batch = verdict_batch(&state, "run-1", true, 201);
        add(&mut state, batch);
        assert!(!planning_breakdown(&state.scores)[0].contains("since judged it poor"));
    }

    #[test]
    fn the_latest_verdict_stands() {
        let verdict = |run_id: &str, approved| Verdict {
            run_id: run_id.into(),
            approved,
        };
        let verdicts = [
            verdict("a", false),
            verdict("b", true),
            verdict("a", true),
            verdict("b", false),
        ];
        assert_eq!(judged_poor(&verdicts), vec!["b"]);
        assert_eq!(verdict_on(&verdicts, "a"), Some(true));
        assert_eq!(verdict_on(&verdicts, "c"), None);
    }

    #[test]
    fn a_word_is_one_bounded_line() {
        assert_eq!(word("a\nb\u{7f}"), "a b ");
        assert_eq!(word(&"x".repeat(80)).len(), 60);
    }
}
