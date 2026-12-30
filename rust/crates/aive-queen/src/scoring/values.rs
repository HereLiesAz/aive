//! What each outcome is worth, and how the app tunes it (the owner's ruling of 2026-12-25).
//!
//! The app alone sets values: nothing here takes a value from the queen, an agent or a model. A change of values is
//! judged only by what the runs came to (finished, retries, the keeper's verdict), never by score totals, which the
//! values themselves move. A verdict can change later, so what was kept or dropped is judged again on what is known now.

use std::collections::HashMap;

use indexmap::IndexMap;
use serde::{Deserialize, Serialize};

use super::{Area, Signal, State};
use crate::{read, write};

/// One tunable value. Its sign is fixed for good; only the size moves. Outcomes worth nothing (an unchecked finish, a
/// provider's fault, a stopped run, an unreviewed plan) have no entry and stay nothing.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub(crate) enum ScoreValue {
    PlanStartedAsWritten,
    PlanEdited,
    PlanDeclined,
    StepPassedCheck,
    /// One retry, taken off the step and again off the run.
    StepRetried,
    /// A step that failed, on top of what its retries already cost.
    StepFailed,
    PleaHeld,
    PleaFailed,
    SuggestionTaken,
    SuggestionDeclined,
    RunFinished,
    RunFailed,
    KeeperVerdict,
}

use ScoreValue as V;

/// Every value, in the order the tuning rule moves them.
const ALL: [ScoreValue; 13] = [
    V::PlanStartedAsWritten,
    V::PlanEdited,
    V::PlanDeclined,
    V::StepPassedCheck,
    V::StepRetried,
    V::StepFailed,
    V::PleaHeld,
    V::PleaFailed,
    V::SuggestionTaken,
    V::SuggestionDeclined,
    V::RunFinished,
    V::RunFailed,
    V::KeeperVerdict,
];

impl ScoreValue {
    fn sign(self) -> i64 {
        match self {
            V::PlanStartedAsWritten
            | V::PlanEdited
            | V::StepPassedCheck
            | V::PleaHeld
            | V::SuggestionTaken
            | V::RunFinished
            | V::KeeperVerdict => 1,
            V::PlanDeclined
            | V::StepRetried
            | V::StepFailed
            | V::PleaFailed
            | V::SuggestionDeclined
            | V::RunFailed => -1,
        }
    }

    /// The size first merged.
    fn initial(self) -> i64 {
        match self {
            V::PlanEdited | V::StepRetried | V::SuggestionTaken | V::SuggestionDeclined => 1,
            V::PlanDeclined | V::StepPassedCheck | V::StepFailed | V::PleaHeld | V::PleaFailed => 2,
            V::PlanStartedAsWritten => 3,
            V::KeeperVerdict => 4,
            V::RunFinished | V::RunFailed => 5,
        }
    }
}

const MIN_SIZE: i64 = 1;
const MAX_SIZE: i64 = 10;

/// How many finished runs each set of values is judged over.
const TUNING_WINDOW: usize = 8;

/// The values in force: a size per [`ScoreValue`], its initial one where there is none.
pub(crate) type Sizes = IndexMap<ScoreValue, i64>;

/// The size of `value`, always within bounds, whatever was stored.
pub(crate) fn size(sizes: &Sizes, value: ScoreValue) -> i64 {
    sizes
        .get(&value)
        .copied()
        .unwrap_or_else(|| value.initial())
        .clamp(MIN_SIZE, MAX_SIZE)
}

/// The signed points `value` is worth.
pub(crate) fn points(sizes: &Sizes, value: ScoreValue) -> i64 {
    value.sign() * size(sizes, value)
}

/// What a confirmed pass adds after `retries`: with those already taken off, the step comes to the pass less them,
/// never below 0.
pub(crate) fn step_pass(sizes: &Sizes, retries: i64) -> i64 {
    size(sizes, V::StepPassedCheck).max(retries * size(sizes, V::StepRetried))
}

/// A run that finished or failed: the base, less each retry. The keeper's verdict is a line of its own.
pub(crate) fn run_end(sizes: &Sizes, completed: bool, retries: i64) -> i64 {
    let base = if completed {
        V::RunFinished
    } else {
        V::RunFailed
    };
    points(sizes, base) + retries * points(sizes, V::StepRetried)
}

/// How good one run was, from its outcome alone: the keeper's verdict first (good 4, none 2, poor 0), then finishing
/// (2), then doing so without retries (2, less one a retry). No score or value enters into it.
fn quality(finished: bool, retries: i64, approved: Option<bool>) -> i64 {
    let verdict = match approved {
        Some(true) => 4,
        None => 2,
        Some(false) => 0,
    };
    verdict
        + if finished {
            2 + (2 - retries).max(0)
        } else {
            0
        }
}

/// One set of values that was in force. Version 0 is the initial values; version n is the n-th epoch.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub(crate) struct Epoch {
    /// The sizes in force during this epoch.
    pub(crate) sizes: Sizes,
    /// The sizes a trial that does not help returns to.
    pub(crate) accepted: Sizes,
    /// The run quality a trial has to beat; `None` when this epoch is measuring the accepted sizes.
    pub(crate) baseline: Option<i64>,
    /// Which move of the fixed rotation is on trial, or comes next.
    pub(crate) cursor: usize,
    /// The swarms whose outcomes closed the epoch before this one and led to it.
    pub(crate) judged: Vec<String>,
}

/// The version of values in force.
pub(crate) fn version_now(state: &State) -> i64 {
    state.epochs.len() as i64
}

/// The sizes of `version`; the initial ones for version 0 or one there is no record of.
pub(crate) fn sizes_of(state: &State, version: i64) -> Sizes {
    usize::try_from(version - 1)
        .ok()
        .and_then(|at| state.epochs.get(at))
        .map(|epoch| epoch.sizes.clone())
        .unwrap_or_default()
}

/// The version of values `run_id` was planned under; the one in force for a run with no plan line.
pub(crate) fn version_for(state: &State, run_id: &str) -> i64 {
    let key = super::lines::plan_key(run_id);
    state
        .scores
        .iter()
        .find(|line| line.key.as_deref() == Some(key.as_str()))
        .map_or_else(|| version_now(state), |line| line.values_version)
}

/// The quality of each ended swarm as it is known now, by swarm. A stopped one is not judged.
fn qualities(state: &State) -> HashMap<&str, i64> {
    let mut ends: HashMap<&str, Vec<&super::Entry>> = HashMap::new();
    for line in state.scores.iter().filter(|line| line.area == Area::RunEnd) {
        ends.entry(&line.run_id).or_default().push(line);
    }
    ends.into_iter()
        .filter_map(|(run_id, lines)| {
            let end = lines
                .iter()
                .rfind(|line| line.signal != Signal::KeeperVerdict)?;
            let finished = end.finished?;
            let approved = lines.iter().rev().find_map(|line| line.approved);
            Some((
                run_id,
                quality(finished, end.retries.unwrap_or(0), approved),
            ))
        })
        .collect()
}

/// The judged swarms planned under the values in force, in the order planned.
fn judged_runs(state: &State, qualities: &HashMap<&str, i64>) -> Vec<String> {
    let version = version_now(state);
    state
        .scores
        .iter()
        .filter(|line| {
            line.area == Area::Plan
                && line.values_version == version
                && qualities.contains_key(line.run_id.as_str())
        })
        .map(|line| line.run_id.clone())
        .collect()
}

fn total(qualities: &HashMap<&str, i64>, runs: &[String]) -> i64 {
    runs.iter()
        .map(|run| qualities.get(run.as_str()).copied().unwrap_or(0))
        .sum()
}

/// One move of the rotation: each value one up, then one down.
fn a_move(cursor: usize) -> (ScoreValue, i64) {
    let at = cursor % MOVES;
    (ALL[at / 2], if at % 2 == 0 { 1 } else { -1 })
}

const MOVES: usize = ALL.len() * 2;

/// The accepted sizes as the verdicts now stand: every move that was tried and judged is judged again on the swarms that
/// judged it, and counts only if they still come out strictly better with it. A trial that a changed verdict cut short
/// counts for nothing.
fn accepted_now(state: &State, qualities: &HashMap<&str, i64>) -> Sizes {
    let mut accepted = Sizes::new();
    for pair in state.epochs.windows(2) {
        let (trial, after) = (&pair[0], &pair[1]);
        if trial.baseline.is_none()
            || after.judged.is_empty()
            || total(qualities, &after.judged) <= total(qualities, &trial.judged)
        {
            continue;
        }
        let (value, step) = a_move(trial.cursor);
        let moved = (size(&accepted, value) + step).clamp(MIN_SIZE, MAX_SIZE);
        accepted.insert(value, moved);
    }
    accepted
}

/// The first move at or after `cursor` that stays within bounds, applied to `accepted`, to be judged against
/// `baseline` over the swarms `judged`.
fn trial(accepted: &Sizes, cursor: usize, baseline: i64, judged: Vec<String>) -> Epoch {
    let mut at = cursor % MOVES;
    loop {
        let (value, step) = a_move(at);
        let moved = size(accepted, value) + step;
        if (MIN_SIZE..=MAX_SIZE).contains(&moved) {
            let mut sizes = accepted.clone();
            sizes.insert(value, moved);
            return Epoch {
                sizes,
                accepted: accepted.clone(),
                baseline: Some(baseline),
                cursor: at,
                judged,
            };
        }
        at = (at + 1) % MOVES;
    }
}

/// The tuning rule, a one-value-at-a-time hill climb: deterministic, and `None` until [`TUNING_WINDOW`] runs planned
/// under the values in force have ended. The accepted values are measured, then one value is moved by one and measured
/// the same way. The move is kept only if the runs came out strictly better, and then tried once more; otherwise the
/// accepted values return, are measured afresh, and the next move follows.
///
/// Where a changed verdict means a move was kept or dropped wrongly, the accepted sizes are put right first, at once,
/// and are measured afresh. Lines already written keep their points.
pub(crate) fn next_epoch(state: &State) -> Option<Epoch> {
    let now = state.epochs.last().cloned().unwrap_or_default();
    let qualities = qualities(state);
    let accepted = accepted_now(state, &qualities);
    if ALL
        .iter()
        .any(|&value| size(&accepted, value) != size(&now.accepted, value))
    {
        return Some(Epoch {
            sizes: accepted.clone(),
            accepted,
            baseline: None,
            cursor: now.cursor,
            judged: Vec::new(),
        });
    }
    let mut window = judged_runs(state, &qualities);
    window.truncate(TUNING_WINDOW);
    if window.len() < TUNING_WINDOW {
        return None;
    }
    let quality = total(&qualities, &window);
    let Some(started) = now.baseline else {
        return Some(trial(&now.accepted, now.cursor, quality, window));
    };
    // The bar is what its swarms are worth now, not what they were worth when the trial began.
    let baseline = if now.judged.is_empty() {
        started
    } else {
        total(&qualities, &now.judged)
    };
    Some(if quality > baseline {
        trial(&now.sizes, now.cursor, quality, window)
    } else {
        Epoch {
            sizes: now.accepted.clone(),
            accepted: now.accepted.clone(),
            baseline: None,
            cursor: (now.cursor + 1) % MOVES,
            judged: window,
        }
    })
}

/// The fixed numbers of scoring and of the app's choices, which the app asks for once.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Limits {
    min_size: i64,
    max_size: i64,
    tuning_window: usize,
    epsilon: f64,
    min_closed_results: i64,
    signs: IndexMap<ScoreValue, i64>,
}

#[derive(Deserialize)]
struct ValueOf {
    sizes: Sizes,
    value: ScoreValue,
}

#[derive(Serialize)]
struct Worth {
    size: i64,
    points: i64,
}

#[derive(Deserialize)]
struct StepPass {
    sizes: Sizes,
    retries: i64,
}

#[derive(Deserialize)]
struct RunEnd {
    sizes: Sizes,
    completed: bool,
    retries: i64,
}

#[derive(Deserialize)]
struct Quality {
    finished: bool,
    retries: i64,
    approved: Option<bool>,
}

pub(super) fn call(op: &str, json: &str) -> Option<Result<String, String>> {
    Some(match op {
        "limits" => write(&Limits {
            min_size: MIN_SIZE,
            max_size: MAX_SIZE,
            tuning_window: TUNING_WINDOW,
            epsilon: super::choices::DEFAULT_EPSILON,
            min_closed_results: super::choices::MIN_CLOSED_RESULTS,
            signs: ALL.iter().map(|&value| (value, value.sign())).collect(),
        }),
        "value" => read::<ValueOf>(json).and_then(|ask| {
            write(&Worth {
                size: size(&ask.sizes, ask.value),
                points: points(&ask.sizes, ask.value),
            })
        }),
        "stepPass" => {
            read::<StepPass>(json).and_then(|ask| write(&step_pass(&ask.sizes, ask.retries)))
        }
        "runEnd" => read::<RunEnd>(json)
            .and_then(|ask| write(&run_end(&ask.sizes, ask.completed, ask.retries))),
        "quality" => read::<Quality>(json)
            .and_then(|ask| write(&quality(ask.finished, ask.retries, ask.approved))),
        "nextEpoch" => read::<State>(json).and_then(|state| write(&next_epoch(&state))),
        _ => return None,
    })
}

#[cfg(test)]
pub(crate) mod tests {
    use super::super::lines;
    use super::super::{ledger, Batch, Entry};
    use super::*;

    /// The stored ledger as the app keeps it, for tests.
    pub(crate) fn add(state: &mut State, batch: Batch) -> Vec<Entry> {
        ledger::tests::add(state, batch)
    }

    /// Plans `count` runs and ends each as given; the lines are written as the app writes them, without a journal.
    fn runs(state: &mut State, planned: &mut i64, count: usize, finished: bool, retries: i64) {
        for _ in 0..count {
            *planned += 1;
            let run_id = format!("run-{planned}");
            plan(state, &run_id, *planned);
            let key = lines::plan_key(&run_id);
            let mut end = state
                .scores
                .iter()
                .find(|line| line.key.as_deref() == Some(key.as_str()))
                .unwrap()
                .clone();
            end.id = String::new();
            end.key = Some(format!("run:{run_id}"));
            end.area = Area::RunEnd;
            end.signal = Signal::RunOutcome;
            end.finished = Some(finished);
            end.retries = Some(retries);
            add(
                state,
                Batch {
                    scores: vec![end],
                    ..Batch::default()
                },
            );
        }
    }

    fn plan(state: &mut State, run_id: &str, at: i64) {
        let batch = lines::plan_batch(state, lines::PlanDecision::StartedAsWritten, 1, run_id, at);
        add(state, batch);
    }

    /// The plan of the run after a window, which is when the rule runs.
    fn plan_again(state: &mut State, planned: &mut i64) {
        *planned += 1;
        plan(state, &format!("run-{planned}"), *planned);
    }

    fn one(value: ScoreValue, size: i64) -> Sizes {
        Sizes::from([(value, size)])
    }

    #[test]
    fn nothing_moves_before_a_window_of_runs_has_ended() {
        let (mut state, mut planned) = (State::default(), 0);
        runs(&mut state, &mut planned, TUNING_WINDOW - 1, true, 0);
        plan_again(&mut state, &mut planned);
        assert_eq!(state.epochs, Vec::new());
    }

    #[test]
    fn a_move_is_kept_only_when_the_runs_come_out_better() {
        let (mut state, mut planned) = (State::default(), 0);
        runs(&mut state, &mut planned, TUNING_WINDOW, false, 0);
        runs(&mut state, &mut planned, TUNING_WINDOW, true, 0);
        assert_eq!(state.epochs.len(), 1);
        assert_eq!(state.epochs[0].sizes, one(V::PlanStartedAsWritten, 4));
        assert_eq!(
            state
                .scores
                .iter()
                .rfind(|line| line.area == Area::Plan)
                .unwrap()
                .points,
            4
        );
        assert_eq!(state.scores[0].points, 3);
        plan_again(&mut state, &mut planned);
        let accepted = state.epochs.last().unwrap();
        assert_eq!(accepted.accepted, one(V::PlanStartedAsWritten, 4));
        assert_eq!(accepted.sizes, one(V::PlanStartedAsWritten, 5));
    }

    #[test]
    fn higher_scores_with_no_better_runs_are_undone() {
        let (mut state, mut planned) = (State::default(), 0);
        runs(&mut state, &mut planned, TUNING_WINDOW * 2, true, 0);
        plan_again(&mut state, &mut planned);
        let back = state.epochs.last().unwrap();
        assert_eq!(back.sizes, Sizes::new());
        assert_eq!(back.baseline, None);
        assert_eq!(back.cursor, 1);
    }

    #[test]
    fn a_verdict_changed_later_undoes_the_move_its_runs_had_kept() {
        let (mut state, mut planned) = (State::default(), 0);
        runs(&mut state, &mut planned, TUNING_WINDOW, false, 0);
        runs(&mut state, &mut planned, TUNING_WINDOW, true, 2);
        plan_again(&mut state, &mut planned);
        assert_eq!(
            state.epochs.last().unwrap().accepted,
            one(V::PlanStartedAsWritten, 4)
        );
        for n in TUNING_WINDOW + 1..=TUNING_WINDOW * 2 {
            let batch = lines::verdict_batch(&state, &format!("run-{n}"), false, 100);
            add(&mut state, batch);
        }
        plan_again(&mut state, &mut planned);
        let corrected = state.epochs.last().unwrap();
        assert_eq!(corrected.accepted, Sizes::new());
        assert_eq!(corrected.sizes, Sizes::new());
        assert_eq!(corrected.baseline, None);
        plan_again(&mut state, &mut planned);
        assert_eq!(state.epochs.len(), 3);
    }

    #[test]
    fn signs_and_bounds_hold_whatever_is_stored() {
        let wild: Sizes = ALL.iter().map(|&value| (value, -100)).collect();
        let huge: Sizes = ALL.iter().map(|&value| (value, 100)).collect();
        for value in ALL {
            assert_eq!(points(&wild, value), value.sign() * MIN_SIZE);
            assert_eq!(points(&huge, value), value.sign() * MAX_SIZE);
        }
    }

    #[test]
    fn quality_comes_from_outcomes_alone() {
        assert!(quality(true, 0, Some(true)) > quality(true, 0, None));
        assert!(quality(true, 0, None) > quality(true, 1, None));
        assert!(quality(true, 5, None) > quality(false, 0, None));
        assert!(quality(false, 0, None) > quality(false, 0, Some(false)));
    }

    #[test]
    fn values_cross_as_json() {
        assert_eq!(
            super::super::call("value", r#"{"sizes":{"PleaHeld":7},"value":"PleaHeld"}"#),
            Ok(r#"{"size":7,"points":7}"#.to_owned())
        );
        assert_eq!(
            super::super::call("nextEpoch", r#"{"scores":[],"epochs":[]}"#),
            Ok("null".to_owned())
        );
    }
}
