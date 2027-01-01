//! The app's side of reward learning: which choices (role, model or Source, procedure, habit) worked, and which the app
//! favours while now and then trying another.

use std::cmp::Ordering;
use std::collections::{HashMap, HashSet};

use indexmap::IndexMap;
use serde::{Deserialize, Serialize};

use super::lines::Verdict;
use super::Choice;
use crate::{read, write};

pub(crate) const DEFAULT_EPSILON: f64 = 0.15;

/// Closed results before a creature's record says anything about how reliable it is.
pub(crate) const MIN_CLOSED_RESULTS: i64 = 3;

const MODEL_PART: &str = "model:";
const ROLE_PART: &str = "role:";
const PROVIDER_PART: &str = "provider:";
const HABIT_PART: &str = "habit:";
const PROCEDURE_PART: &str = "procedure:";

/// How a choice of worker is named in the record: the role, then the provider and the model that did it, as far as
/// known.
pub(crate) fn worker_key(
    role_id: Option<&str>,
    provider_id: Option<&str>,
    model: Option<&str>,
) -> String {
    let parts: Vec<String> = [
        (ROLE_PART, role_id),
        (PROVIDER_PART, provider_id),
        (MODEL_PART, model),
    ]
    .into_iter()
    .filter_map(|(part, value)| value.map(|value| format!("{part}{value}")))
    .collect();
    if parts.is_empty() {
        "worker:unknown".to_owned()
    } else {
        parts.join("|")
    }
}

/// The role in a name [`worker_key`] made, or `None` where it names no role.
pub(crate) fn role_in(worker_key: &str) -> Option<&str> {
    worker_key
        .split('|')
        .find_map(|p| p.strip_prefix(ROLE_PART))
}

/// How a formed habit is named in the record: by the one operation it does again.
pub(crate) fn habit_key(operation: &str) -> String {
    format!("{HABIT_PART}{operation}")
}

/// How a procedure (several formed habits in order) is named in the record.
pub(crate) fn procedure_key(operations: &[String]) -> String {
    format!("{PROCEDURE_PART}{}", operations.join(">"))
}

/// Whether two records of one step's outcome say it of the same thing: who did it, the habit it was, or the procedure
/// it ended.
pub(super) fn same_kind(one: &str, other: &str) -> bool {
    [HABIT_PART, PROCEDURE_PART]
        .iter()
        .all(|part| one.starts_with(part) == other.starts_with(part))
}

/// What the app is picking between, and so which part of a recorded choice it is picked by.
#[derive(Debug, Clone, Copy, Deserialize)]
enum Part {
    /// The role and the Source, whatever its model.
    Source,
    /// The role, whichever Source and model did its work.
    Role,
    /// The choice as recorded.
    Whole,
}

impl Part {
    /// `key` as this part reads it, or `None` when it says nothing about it.
    fn of(self, key: &str) -> Option<&str> {
        let worker = !key.starts_with(HABIT_PART) && !key.starts_with(PROCEDURE_PART);
        match self {
            Self::Source => worker.then(|| {
                key.split_once(&format!("|{MODEL_PART}"))
                    .map_or(key, |(before, _)| before)
            }),
            Self::Role => {
                Some(key.split('|').next().unwrap_or(key)).filter(|k| k.starts_with(ROLE_PART))
            }
            Self::Whole => Some(key),
        }
    }
}

#[derive(Debug, Deserialize)]
struct StandingAsk {
    part: Part,
    verdicts: Vec<Verdict>,
    choices: Vec<Choice>,
}

/// A record that stands: its place in the list asked about, and how it is read now.
#[derive(Debug, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
struct Standing {
    from: usize,
    choice_key: String,
    succeeded: bool,
}

/// The outcomes as they are believed now, to pick by a part. Worked out from the whole record at every reading: a success
/// that was withdrawn later stops counting at once. While the keeper's latest verdict calls a run a poor result, its
/// successes count as failures; a finish no test or CI step checked counts only once its run has a verdict, as that
/// verdict says.
fn standing(ask: &StandingAsk) -> Vec<Standing> {
    let verdicts: HashMap<&str, bool> = ask
        .verdicts
        .iter()
        .map(|verdict| (verdict.run_id.as_str(), verdict.approved))
        .collect();
    let mut standing: Vec<(usize, &str, &Choice)> = Vec::new();
    for (from, record) in ask.choices.iter().enumerate() {
        if record.withdraws {
            // A procedure is taken back alone when an earlier step of it is done again; a step takes back all that was
            // said of it.
            let procedure_only = record.choice_key.starts_with(PROCEDURE_PART);
            standing.retain(|(_, key, it)| {
                !(it.succeeded
                    && it.run_id == record.run_id
                    && it.task_id == record.task_id
                    && (!procedure_only || key.starts_with(PROCEDURE_PART)))
            });
        } else if let Some(key) = ask.part.of(&record.choice_key) {
            standing.push((from, key, record));
        }
    }
    // A step a later test or CI step confirmed has two records; the checked one is the one that counts.
    let confirmed: HashSet<(&str, &str)> = standing
        .iter()
        .filter(|(_, _, record)| record.checked && record.succeeded)
        .map(|(_, _, record)| (record.run_id.as_str(), record.task_id.as_str()))
        .collect();
    standing
        .into_iter()
        .filter_map(|(from, key, record)| {
            let approved = verdicts.get(record.run_id.as_str()).copied();
            let waiting = approved.is_none()
                || confirmed.contains(&(record.run_id.as_str(), record.task_id.as_str()));
            (record.checked || !waiting).then(|| Standing {
                from,
                choice_key: key.to_owned(),
                succeeded: record.succeeded && approved != Some(false),
            })
        })
        .collect()
}

/// What ranking reads of a record.
#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Mark {
    choice_key: String,
    succeeded: bool,
    retries: i64,
}

/// One choice's results added up.
#[derive(Debug, Clone, Copy, Default)]
struct Tally {
    held: i64,
    results: i64,
    retries: i64,
}

impl Tally {
    fn add(&mut self, mark: &Mark) {
        self.held += i64::from(mark.succeeded);
        self.results += 1;
        self.retries += mark.retries;
    }

    fn of(records: &[Mark], key: &str) -> Self {
        records.iter().filter(|mark| mark.choice_key == key).fold(
            Self::default(),
            |mut tally, mark| {
                tally.add(mark);
                tally
            },
        )
    }

    /// What is expected of it: its successes among its attempts, a retry counting as an attempt that failed, with one of
    /// each added, so nothing known is an even chance and one lucky success does not outrank a long good record.
    fn expected(self) -> f64 {
        (self.held as f64 + 1.0) / ((self.results + self.retries) as f64 + 2.0)
    }

    /// Observed success rate, or `None` with no recorded outcomes.
    fn rate(self) -> Option<f64> {
        (self.results > 0).then_some(self.held as f64 / self.results as f64)
    }
}

/// How one creature's closed results stand.
#[derive(Debug, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
struct Reliability {
    choice_key: String,
    held: i64,
    results: i64,
    retries: i64,
    expected: f64,
    role_id: Option<String>,
    provider_id: Option<String>,
}

fn named(key: &str, part: &str) -> Option<String> {
    key.split('|')
        .find_map(|piece| piece.strip_prefix(part))
        .map(str::to_owned)
}

/// The order of the app's own strings.
fn utf16_order(one: &str, other: &str) -> Ordering {
    one.encode_utf16().cmp(other.encode_utf16())
}

/// Every creature with at least `minimum` closed results, the most reliable first. One with fewer is unknown, not
/// unreliable, so it is left out.
fn ranking(records: &[Mark], minimum: i64) -> Vec<Reliability> {
    let mut tallies: IndexMap<&str, Tally> = IndexMap::new();
    for mark in records {
        tallies.entry(&mark.choice_key).or_default().add(mark);
    }
    let mut out: Vec<Reliability> = tallies
        .into_iter()
        .filter(|(_, tally)| tally.results >= minimum)
        .map(|(key, tally)| Reliability {
            choice_key: key.to_owned(),
            held: tally.held,
            results: tally.results,
            retries: tally.retries,
            expected: tally.expected(),
            role_id: named(key, ROLE_PART),
            provider_id: named(key, PROVIDER_PART),
        })
        .collect();
    out.sort_by(|a, b| {
        b.expected
            .total_cmp(&a.expected)
            .then_with(|| utf16_order(&a.choice_key, &b.choice_key))
    });
    out
}

/// The places of `candidates`, ranked by what is expected of them. Ties preserve the caller's order.
fn ranked(records: &[Mark], candidates: &[String]) -> Vec<usize> {
    let expected: Vec<f64> = candidates
        .iter()
        .map(|key| Tally::of(records, key).expected())
        .collect();
    let mut order: Vec<usize> = (0..candidates.len()).collect();
    order.sort_by(|&a, &b| expected[b].total_cmp(&expected[a]));
    order
}

/// The best-ranked candidate when `roll >= epsilon`; otherwise an alternative (an unseen one if there is one), so new
/// choices get tried.
fn select(records: &[Mark], candidates: &[String], roll: f64, epsilon: f64) -> Option<usize> {
    let ranked = ranked(records, candidates);
    let (&best, alternatives) = ranked.split_first()?;
    if alternatives.is_empty() || roll >= epsilon {
        return Some(best);
    }
    alternatives
        .iter()
        .find(|&&at| Tally::of(records, &candidates[at]).rate().is_none())
        .or_else(|| alternatives.first())
        .copied()
}

/// The one rule by which the app picks by its own record: [`select`] among `candidates`, or `None`, which leaves the
/// choice to the caller's own order, when there is nothing to choose between or nothing recorded for any of them.
fn choose(records: &[Mark], candidates: &[String], roll: f64, epsilon: f64) -> Option<usize> {
    let recorded = candidates
        .iter()
        .any(|key| records.iter().any(|mark| mark.choice_key == *key));
    if candidates.len() < 2 || !recorded {
        None
    } else {
        select(records, candidates, roll, epsilon)
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct WorkerKey {
    role_id: Option<String>,
    provider_id: Option<String>,
    model: Option<String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct RateAsk {
    records: Vec<Mark>,
    choice_key: String,
}

#[derive(Deserialize)]
struct RankingAsk {
    records: Vec<Mark>,
    minimum: i64,
}

#[derive(Deserialize)]
struct RankedAsk {
    records: Vec<Mark>,
    candidates: Vec<String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct SelectAsk {
    records: Vec<Mark>,
    candidates: Vec<String>,
    explore_roll: f64,
    epsilon: f64,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct ChooseAsk {
    records: Vec<Mark>,
    candidates: Vec<String>,
    explore_roll: f64,
    /// [`DEFAULT_EPSILON`] as an agent queen set it.
    #[serde(default)]
    epsilon: Option<f64>,
}

pub(super) fn call(op: &str, json: &str) -> Option<Result<String, String>> {
    Some(match op {
        "workerKey" => read::<WorkerKey>(json).and_then(|ask| {
            write(&worker_key(
                ask.role_id.as_deref(),
                ask.provider_id.as_deref(),
                ask.model.as_deref(),
            ))
        }),
        "habitKey" => read::<String>(json).and_then(|operation| write(&habit_key(&operation))),
        "procedureKey" => {
            read::<Vec<String>>(json).and_then(|operations| write(&procedure_key(&operations)))
        }
        "standing" => read::<StandingAsk>(json).and_then(|ask| write(&standing(&ask))),
        "successRate" => read::<RateAsk>(json)
            .and_then(|ask| write(&Tally::of(&ask.records, &ask.choice_key).rate())),
        "ranking" => {
            read::<RankingAsk>(json).and_then(|ask| write(&ranking(&ask.records, ask.minimum)))
        }
        "ranked" => {
            read::<RankedAsk>(json).and_then(|ask| write(&ranked(&ask.records, &ask.candidates)))
        }
        "select" => read::<SelectAsk>(json).and_then(|ask| {
            write(&select(
                &ask.records,
                &ask.candidates,
                ask.explore_roll,
                ask.epsilon,
            ))
        }),
        "choose" => read::<ChooseAsk>(json).and_then(|ask| {
            let epsilon = ask.epsilon.unwrap_or(DEFAULT_EPSILON);
            write(&choose(
                &ask.records,
                &ask.candidates,
                ask.explore_roll,
                epsilon,
            ))
        }),
        _ => return None,
    })
}

#[cfg(test)]
pub(crate) mod tests {
    use super::super::State;
    use super::*;

    /// The choice keys of `state` that stand to pick by `part`, and whether each succeeded.
    pub(crate) fn standing_of(state: &State, part: &str) -> Vec<(String, bool)> {
        standing(&StandingAsk {
            part: serde_json::from_value(part.into()).unwrap(),
            verdicts: state
                .scores
                .iter()
                .filter_map(|line| {
                    line.approved.map(|approved| Verdict {
                        run_id: line.run_id.clone(),
                        approved,
                    })
                })
                .collect(),
            choices: state.choices.clone(),
        })
        .into_iter()
        .map(|record| (record.choice_key, record.succeeded))
        .collect()
    }

    fn mark(key: &str, succeeded: bool, retries: i64) -> Mark {
        Mark {
            choice_key: key.into(),
            succeeded,
            retries,
        }
    }

    fn keys(names: &[&str]) -> Vec<String> {
        names.iter().map(|&name| name.to_owned()).collect()
    }

    fn outcome(provider: &str, run: &str, succeeded: bool) -> Choice {
        Choice {
            choice_key: worker_key(Some("writer"), Some(provider), Some("m1")),
            run_id: run.into(),
            task_id: "t".into(),
            succeeded,
            retries: 0,
            cost_usd: None,
            at_epoch_millis: 1,
            withdraws: false,
            checked: true,
        }
    }

    #[test]
    fn candidates_rank_by_record_with_a_neutral_prior() {
        let records = [mark("good", true, 0), mark("bad", false, 0)];
        let candidates = keys(&["bad", "unseen", "good"]);
        assert_eq!(Tally::of(&records, "good").rate(), Some(1.0));
        assert_eq!(Tally::of(&records, "bad").rate(), Some(0.0));
        assert_eq!(Tally::of(&records, "unseen").rate(), None);
        assert_eq!(ranked(&records, &candidates), vec![2, 1, 0]);
        assert_eq!(select(&records, &candidates, 0.5, DEFAULT_EPSILON), Some(2));
        assert_eq!(
            select(&records, &candidates, 0.05, DEFAULT_EPSILON),
            Some(1)
        );
        assert_eq!(select(&records, &[], 0.0, DEFAULT_EPSILON), None);
        assert_eq!(
            choose(&records, &keys(&["unseen", "other"]), 0.5, DEFAULT_EPSILON),
            None
        );
        assert_eq!(
            choose(&records, &keys(&["good"]), 0.5, DEFAULT_EPSILON),
            None
        );
    }

    #[test]
    fn reliability_ranks_only_creatures_with_enough_closed_results() {
        let steady = worker_key(Some("steady"), Some("p"), None);
        let shaky = worker_key(Some("shaky"), Some("p"), None);
        let mut records: Vec<Mark> = (1..=3).map(|_| mark(&steady, true, 0)).collect();
        records.extend((4..=6).map(|n| mark(&shaky, n == 4, 1)));
        records.push(mark("role:new", false, 0));
        let out = ranking(&records, MIN_CLOSED_RESULTS);
        assert_eq!(
            out.iter()
                .map(|it| it.role_id.as_deref())
                .collect::<Vec<_>>(),
            vec![Some("steady"), Some("shaky")]
        );
        assert_eq!((out[0].held, out[0].results), (3, 3));
        assert_eq!((out[1].held, out[1].results, out[1].retries), (1, 3, 3));
        assert_eq!(out[0].provider_id.as_deref(), Some("p"));
    }

    #[test]
    fn a_part_reads_only_what_it_picks_by() {
        let key = "role:w|provider:a|model:m";
        assert_eq!(Part::Source.of(key), Some("role:w|provider:a"));
        assert_eq!(Part::Role.of(key), Some("role:w"));
        assert_eq!(Part::Whole.of(key), Some(key));
        assert_eq!(Part::Source.of("habit:x"), None);
        assert_eq!(Part::Source.of("procedure:x>y"), None);
        assert_eq!(Part::Role.of("provider:a"), None);
        assert_eq!(worker_key(None, None, None), "worker:unknown");
    }

    #[test]
    fn a_success_taken_back_later_stops_counting() {
        let mut ask = StandingAsk {
            part: Part::Source,
            verdicts: Vec::new(),
            choices: vec![outcome("b", "r1", true)],
        };
        assert_eq!(standing(&ask).len(), 1);
        let mut back = outcome("b", "r1", false);
        back.withdraws = true;
        ask.choices.push(back);
        assert_eq!(standing(&ask), Vec::new());
    }

    #[test]
    fn a_finish_nothing_checked_counts_only_as_the_verdict_says() {
        let mut unchecked = outcome("a", "r1", true);
        unchecked.checked = false;
        let mut ask = StandingAsk {
            part: Part::Whole,
            verdicts: Vec::new(),
            choices: vec![unchecked],
        };
        assert_eq!(standing(&ask), Vec::new());
        for approved in [true, false] {
            ask.verdicts.push(Verdict {
                run_id: "r1".into(),
                approved,
            });
            assert_eq!(standing(&ask)[0].succeeded, approved);
        }
    }
}
