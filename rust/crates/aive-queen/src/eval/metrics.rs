//! The figures of the collective evaluation. A live run feeds them like this: for each task and each mode, a runner
//! spends a stated budget, collects every agent's initial answer and the final recorded answers, a deterministic
//! verifier sets the outcome, and the runner appends one trial. Only verified outcomes are used: an unverified trial is
//! counted separately and never as success or failure.

use std::collections::HashSet;

use indexmap::IndexMap;
use serde::{Deserialize, Serialize};

use crate::nanny::trim;

/// The way a task was done.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub(crate) enum Mode {
    Isolated,
    Centralized,
    Collective,
}

/// Every mode, in the order a report lists them.
const MODES: [Mode; 3] = [Mode::Isolated, Mode::Centralized, Mode::Collective];

/// Tri-state verification: only Pass and Fail enter quality and correlation figures.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub(crate) enum Verified {
    Pass,
    Fail,
    Unverified,
}

/// One agent's first answer.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct AgentAnswer {
    agent_id: String,
    answer: String,
    correct: Option<bool>,
}

/// One trial. `final_positions` are the distinct positions still present in the final record.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Trial {
    task_id: String,
    mode: Mode,
    budget_spent: f64,
    verified: Verified,
    initial_answers: Vec<AgentAnswer>,
    final_positions: Vec<String>,
}

/// The trials to group, and how far apart their spending may be.
#[derive(Deserialize)]
pub(crate) struct Matching {
    trials: Vec<Trial>,
    tolerance: f64,
}

/// The trial of one mode, by its place in the list that was asked about.
#[derive(Debug, PartialEq, Serialize)]
pub(crate) struct Pick {
    mode: Mode,
    index: usize,
}

/// Trials of one task grouped across modes.
#[derive(Debug, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Group {
    task_id: String,
    trials: Vec<Pick>,
}

/// The tasks whose modes, at least two of them, all spent within the tolerance of the same budget, by task id.
pub(crate) fn matched(ask: Matching) -> Vec<Group> {
    let mut tasks: IndexMap<&str, IndexMap<Mode, usize>> = IndexMap::new();
    for (index, trial) in ask.trials.iter().enumerate() {
        tasks
            .entry(&trial.task_id)
            .or_default()
            .entry(trial.mode)
            .or_insert(index);
    }
    let mut groups: Vec<Group> = tasks
        .into_iter()
        .filter_map(|(task, by_mode)| {
            if by_mode.len() < 2 {
                return None;
            }
            let budgets = by_mode.values().map(|&at| ask.trials[at].budget_spent);
            let high = budgets.clone().fold(f64::NEG_INFINITY, f64::max);
            let low = budgets.fold(f64::INFINITY, f64::min);
            if high <= 0.0 || (high - low) / high > ask.tolerance {
                return None;
            }
            Some(Group {
                task_id: task.to_owned(),
                trials: by_mode
                    .into_iter()
                    .map(|(mode, index)| Pick { mode, index })
                    .collect(),
            })
        })
        .collect();
    // The app orders text by UTF-16 units.
    groups.sort_by(|a, b| a.task_id.encode_utf16().cmp(b.task_id.encode_utf16()));
    groups
}

fn total(values: impl Iterator<Item = f64>) -> f64 {
    values.fold(0.0, |sum, value| sum + value)
}

/// Share of verified trials that passed; `None` when none were verified (never a made-up zero).
pub(crate) fn quality_rate<T: std::borrow::Borrow<Trial>>(trials: &[T]) -> Option<f64> {
    let verified = trials
        .iter()
        .map(|t| t.borrow().verified)
        .filter(|v| *v != Verified::Unverified);
    let all = verified.clone().count();
    (all > 0).then(|| verified.filter(|v| *v == Verified::Pass).count() as f64 / all as f64)
}

/// Total budget over verified successes; `None` with no successes.
pub(crate) fn cost_per_success<T: std::borrow::Borrow<Trial>>(trials: &[T]) -> Option<f64> {
    let wins = trials
        .iter()
        .filter(|t| (*t).borrow().verified == Verified::Pass)
        .count();
    (wins > 0).then(|| total(trials.iter().map(|t| t.borrow().budget_spent)) / wins as f64)
}

/// Two agents, and the trials to compare their errors over.
#[derive(Deserialize)]
pub(crate) struct Correlating {
    trials: Vec<Trial>,
    a: String,
    b: String,
}

/// Pearson correlation of two agents' error indicators over trials where both answered with known correctness. `None`
/// with fewer than 2 shared trials or zero variance in either agent.
pub(crate) fn error_correlation(ask: Correlating) -> Option<f64> {
    let correct = |trial: &Trial, agent: &str| {
        trial
            .initial_answers
            .iter()
            .find(|a| a.agent_id == agent)
            .and_then(|a| a.correct)
    };
    let error = |right: bool| if right { 0.0 } else { 1.0 };
    let pairs: Vec<(f64, f64)> = ask
        .trials
        .iter()
        .filter(|t| t.verified != Verified::Unverified)
        .filter_map(|t| Some((error(correct(t, &ask.a)?), error(correct(t, &ask.b)?))))
        .collect();
    if pairs.len() < 2 {
        return None;
    }
    let mean_x = total(pairs.iter().map(|p| p.0)) / pairs.len() as f64;
    let mean_y = total(pairs.iter().map(|p| p.1)) / pairs.len() as f64;
    let spread_x = total(pairs.iter().map(|p| (p.0 - mean_x) * (p.0 - mean_x))).sqrt();
    let spread_y = total(pairs.iter().map(|p| (p.1 - mean_y) * (p.1 - mean_y))).sqrt();
    if spread_x == 0.0 || spread_y == 0.0 {
        return None;
    }
    Some(total(pairs.iter().map(|p| (p.0 - mean_x) * (p.1 - mean_y))) / (spread_x * spread_y))
}

/// The share of trials whose initial answers disagreed whose final record still holds more than one position. `None`
/// when no trial began with disagreement.
pub(crate) fn disagreement_retention<T: std::borrow::Borrow<Trial>>(trials: &[T]) -> Option<f64> {
    let disagreed: Vec<&Trial> = trials
        .iter()
        .map(std::borrow::Borrow::borrow)
        .filter(|t| {
            t.initial_answers
                .iter()
                .map(|a| trim(&a.answer).to_lowercase())
                .collect::<HashSet<_>>()
                .len()
                > 1
        })
        .collect();
    (!disagreed.is_empty()).then(|| {
        disagreed
            .iter()
            .filter(|t| t.final_positions.len() > 1)
            .count() as f64
            / disagreed.len() as f64
    })
}

/// The trial a group holds under one mode.
#[derive(Deserialize)]
pub(crate) struct Held {
    mode: Mode,
    trial: Trial,
}

/// One mode's figures.
#[derive(Debug, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct ModeReport {
    mode: Mode,
    trials: usize,
    unverified: usize,
    quality: Option<f64>,
    cost_per_success: Option<f64>,
    disagreement_retention: Option<f64>,
}

/// Per-mode report over matched groups only, so modes are compared at comparable budgets.
pub(crate) fn report_by_mode(groups: Vec<Vec<Held>>) -> Vec<ModeReport> {
    MODES
        .into_iter()
        .filter_map(|mode| {
            let trials: Vec<&Trial> = groups
                .iter()
                .filter_map(|group| group.iter().find(|held| held.mode == mode))
                .map(|held| &held.trial)
                .collect();
            (!trials.is_empty()).then(|| ModeReport {
                mode,
                trials: trials.len(),
                unverified: trials
                    .iter()
                    .filter(|t| t.verified == Verified::Unverified)
                    .count(),
                quality: quality_rate(&trials),
                cost_per_success: cost_per_success(&trials),
                disagreement_retention: disagreement_retention(&trials),
            })
        })
        .collect()
}

/// What a trial cost besides budget.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Overhead {
    mode: Mode,
    rounds: i64,
    messages_shown: i64,
}

/// The overheads of a run, and the mode asked about.
#[derive(Deserialize)]
pub(crate) struct Averaging {
    overhead: Vec<Overhead>,
    mode: Mode,
}

fn mean(ask: &Averaging, of: fn(&Overhead) -> i64) -> Option<f64> {
    let values: Vec<i64> = ask
        .overhead
        .iter()
        .filter(|o| o.mode == ask.mode)
        .map(of)
        .collect();
    (!values.is_empty()).then(|| total(values.iter().map(|&v| v as f64)) / values.len() as f64)
}

/// Mean sequential rounds per trial in a mode (a latency proxy, not a clock); `None` with no trials.
pub(crate) fn mean_rounds(ask: Averaging) -> Option<f64> {
    mean(&ask, |o| o.rounds)
}

/// Mean answers shown to other agents per trial in a mode; `None` with no trials.
pub(crate) fn mean_messages_shown(ask: Averaging) -> Option<f64> {
    mean(&ask, |o| o.messages_shown)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn trial(
        task: &str,
        mode: Mode,
        budget: f64,
        verified: Verified,
        a: (&str, bool),
        b: (&str, bool),
        finals: &[&str],
    ) -> Trial {
        let answer = |id: &str, said: (&str, bool)| AgentAnswer {
            agent_id: id.to_owned(),
            answer: said.0.to_owned(),
            correct: Some(said.1),
        };
        Trial {
            task_id: task.to_owned(),
            mode,
            budget_spent: budget,
            verified,
            initial_answers: vec![answer("a", a), answer("b", b)],
            final_positions: finals.iter().map(|&s| s.to_owned()).collect(),
        }
    }

    const X: (&str, bool) = ("x", true);

    #[test]
    fn matched_grouping_drops_unmatched_budgets() {
        let trials = vec![
            trial("t1", Mode::Isolated, 10.0, Verified::Pass, X, X, &[]),
            trial("t1", Mode::Collective, 10.5, Verified::Pass, X, X, &[]),
            trial("t2", Mode::Isolated, 10.0, Verified::Pass, X, X, &[]),
            trial("t2", Mode::Collective, 30.0, Verified::Pass, X, X, &[]),
        ];
        let groups = matched(Matching {
            trials,
            tolerance: 0.1,
        });
        assert_eq!(groups.len(), 1);
        assert_eq!(groups[0].task_id, "t1");
    }

    #[test]
    fn unverified_never_counts_as_success_or_failure() {
        let trials = [
            trial("1", Mode::Isolated, 4.0, Verified::Pass, X, X, &[]),
            trial("2", Mode::Isolated, 6.0, Verified::Unverified, X, X, &[]),
        ];
        assert_eq!(quality_rate(&trials), Some(1.0));
        assert_eq!(cost_per_success(&trials), Some(10.0));
        assert_eq!(quality_rate(&trials[1..]), None);
        assert_eq!(cost_per_success(&trials[1..]), None);
    }

    #[test]
    fn error_correlation_detects_shared_errors() {
        let of = |trials: Vec<Trial>| {
            error_correlation(Correlating {
                trials,
                a: "a".to_owned(),
                b: "b".to_owned(),
            })
        };
        let same = || {
            vec![
                trial(
                    "1",
                    Mode::Isolated,
                    1.0,
                    Verified::Fail,
                    ("x", false),
                    ("x", false),
                    &[],
                ),
                trial(
                    "2",
                    Mode::Isolated,
                    1.0,
                    Verified::Pass,
                    ("y", true),
                    ("y", true),
                    &[],
                ),
            ]
        };
        assert!((of(same()).expect("two trials") - 1.0).abs() < 1e-9);
        let opposite = vec![
            trial(
                "1",
                Mode::Isolated,
                1.0,
                Verified::Pass,
                ("x", false),
                ("y", true),
                &[],
            ),
            trial(
                "2",
                Mode::Isolated,
                1.0,
                Verified::Pass,
                ("y", true),
                ("x", false),
                &[],
            ),
        ];
        assert!((of(opposite).expect("two trials") + 1.0).abs() < 1e-9);
        assert_eq!(of(same().into_iter().take(1).collect()), None);
    }

    #[test]
    fn disagreement_retention_counts_only_initial_disagreements() {
        let no = ("y", false);
        let trials = [
            trial(
                "1",
                Mode::Collective,
                1.0,
                Verified::Pass,
                X,
                no,
                &["x", "y"],
            ),
            trial("2", Mode::Collective, 1.0, Verified::Pass, X, no, &["x"]),
            trial(
                "3",
                Mode::Collective,
                1.0,
                Verified::Pass,
                X,
                ("X ", true),
                &["x"],
            ),
        ];
        assert_eq!(disagreement_retention(&trials), Some(0.5));
        assert_eq!(disagreement_retention(&trials[2..]), None);
    }

    #[test]
    fn a_report_has_one_row_for_each_mode_that_has_trials() {
        let held = |mode, verified| Held {
            mode,
            trial: trial("t1", mode, 10.0, verified, X, X, &[]),
        };
        let report = report_by_mode(vec![vec![
            held(Mode::Collective, Verified::Pass),
            held(Mode::Isolated, Verified::Fail),
        ]]);
        assert_eq!(report.len(), 2);
        assert_eq!(report[0].mode, Mode::Isolated);
        assert_eq!(report[1].quality, Some(1.0));
    }
}
