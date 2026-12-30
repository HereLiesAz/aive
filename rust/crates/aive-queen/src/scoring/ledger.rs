//! The ledger's own rules: how a line is numbered, what a correction carries, how lines add up, and what appending a
//! batch leaves out. Nothing is rewritten or removed.

use std::collections::{HashMap, HashSet};

use indexmap::IndexMap;
use serde::{Deserialize, Serialize};

use super::choices::same_kind;
use super::{cut, Area, Choice, Entry, Signal};
use crate::{read, write};

/// The longest reason a line keeps.
const MAX_REASON_CHARS: usize = 240;

fn line_id(seq: i64) -> String {
    format!("qs-{seq}")
}

/// A line written on its own, numbered `seq`.
#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct NewLine {
    seq: i64,
    run_id: String,
    area: Area,
    signal: Signal,
    points: i64,
    at_epoch_millis: i64,
    choice_ref: String,
    reason: String,
    worker_ref: Option<String>,
}

fn record(line: NewLine) -> Entry {
    Entry {
        id: line_id(line.seq),
        worker_ref: line.worker_ref,
        ..Entry::new(
            &line.run_id,
            line.area,
            line.signal,
            line.points,
            line.at_epoch_millis,
            &line.choice_ref,
            cut(&line.reason, MAX_REASON_CHARS),
        )
    }
}

/// A correction of the line `original_id`, numbered `seq`.
#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Correct {
    seq: i64,
    entries: Vec<Entry>,
    original_id: String,
    delta_points: i64,
    at_epoch_millis: i64,
    reason: String,
}

/// The line that adjusts the original by the delta without modifying history; `None` when there is no original.
fn correct(ask: &Correct) -> Option<Entry> {
    let original = ask.entries.iter().find(|line| line.id == ask.original_id)?;
    Some(Entry {
        id: line_id(ask.seq),
        corrects_id: Some(original.id.clone()),
        worker_ref: original.worker_ref.clone(),
        ..Entry::new(
            &original.run_id,
            original.area,
            Signal::Correction,
            ask.delta_points,
            ask.at_epoch_millis,
            &original.choice_ref,
            cut(&ask.reason, MAX_REASON_CHARS),
        )
    })
}

/// The lines of one run, or of all of them.
#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct BreakdownAsk {
    run_id: Option<String>,
    entries: Vec<Entry>,
}

/// Where the points came from; `entries` are places in the list asked about.
#[derive(Debug, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
struct Breakdown {
    total_points: i64,
    by_area: IndexMap<Area, i64>,
    entries: Vec<usize>,
}

fn breakdown(ask: &BreakdownAsk) -> Breakdown {
    let mut out = Breakdown {
        total_points: 0,
        by_area: IndexMap::new(),
        entries: Vec::new(),
    };
    for (at, line) in ask.entries.iter().enumerate() {
        if ask.run_id.as_ref().is_some_and(|run| *run != line.run_id) {
            continue;
        }
        out.total_points += line.points;
        *out.by_area.entry(line.area).or_insert(0) += line.points;
        out.entries.push(at);
    }
    out
}

/// A line already stored under a key.
#[derive(Debug, Deserialize)]
struct Keyed {
    key: String,
    id: String,
}

/// What appending reads of a line of the batch.
#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Pending {
    key: Option<String>,
    reason: String,
    corrects_id: Option<String>,
}

/// A batch and what is already stored: how many lines, those with keys, and the choice records.
#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Append {
    held: usize,
    keyed: Vec<Keyed>,
    choices: Vec<Choice>,
    scores: Vec<Pending>,
    new_choices: Vec<Choice>,
}

/// A line of the batch that goes in: its place in the batch and what the ledger gives it.
#[derive(Debug, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
struct Added {
    from: usize,
    id: String,
    reason: String,
    corrects_id: Option<String>,
}

/// What goes in, by place in the batch.
#[derive(Debug, Serialize)]
struct Appended {
    scores: Vec<Added>,
    choices: Vec<usize>,
}

/// Whether two records are the same outcome read again, even if the cost known for it has since grown.
fn same_outcome(one: &Choice, other: &Choice) -> bool {
    one.run_id == other.run_id
        && one.task_id == other.task_id
        && one.at_epoch_millis == other.at_epoch_millis
        && one.succeeded == other.succeeded
        && one.withdraws == other.withdraws
        && one.checked == other.checked
        && same_kind(&one.choice_key, &other.choice_key)
}

/// The batch appended: a line whose key is there already, and a choice record that is, are left out. A correction that
/// names a line by its key (one added in the same batch, which had no id yet) is given that line's id.
fn append(ask: &Append) -> Appended {
    let mut keys: HashSet<&str> = ask.keyed.iter().map(|line| line.key.as_str()).collect();
    let fresh: Vec<(usize, &Pending)> = ask
        .scores
        .iter()
        .enumerate()
        .filter(|(_, line)| line.key.as_deref().is_none_or(|key| keys.insert(key)))
        .collect();
    let mut ids: HashMap<&str, String> = ask
        .keyed
        .iter()
        .map(|line| (line.key.as_str(), line.id.clone()))
        .collect();
    let scores = fresh
        .into_iter()
        .enumerate()
        .map(|(index, (from, line))| {
            let id = line_id((ask.held + index) as i64 + 1);
            if let Some(key) = line.key.as_deref() {
                ids.insert(key, id.clone());
            }
            // A corrected line is always before its correction, so its id is known by now.
            let corrects_id = line
                .corrects_id
                .as_deref()
                .map(|named| ids.get(named).cloned().unwrap_or_else(|| named.to_owned()));
            Added {
                from,
                id,
                reason: cut(&line.reason, MAX_REASON_CHARS),
                corrects_id,
            }
        })
        .collect();
    let choices = ask
        .new_choices
        .iter()
        .enumerate()
        .filter(|(_, new)| !ask.choices.iter().any(|old| same_outcome(old, new)))
        .map(|(at, _)| at)
        .collect();
    Appended { scores, choices }
}

pub(super) fn call(op: &str, json: &str) -> Option<Result<String, String>> {
    Some(match op {
        "record" => read::<NewLine>(json).and_then(|line| write(&record(line))),
        "correct" => read::<Correct>(json).and_then(|ask| write(&correct(&ask))),
        "breakdown" => read::<BreakdownAsk>(json).and_then(|ask| write(&breakdown(&ask))),
        "append" => read::<Append>(json).and_then(|ask| write(&append(&ask))),
        _ => return None,
    })
}

#[cfg(test)]
pub(crate) mod tests {
    use super::super::{Batch, State};
    use super::*;

    /// Appends `batch` to `state` as the app's store does; gives the lines added.
    pub(crate) fn add(state: &mut State, batch: Batch) -> Vec<Entry> {
        let answer = append(&Append {
            held: state.scores.len(),
            keyed: state
                .scores
                .iter()
                .filter_map(|line| {
                    line.key.clone().map(|key| Keyed {
                        key,
                        id: line.id.clone(),
                    })
                })
                .collect(),
            choices: state.choices.clone(),
            scores: batch
                .scores
                .iter()
                .map(|line| Pending {
                    key: line.key.clone(),
                    reason: line.reason.clone(),
                    corrects_id: line.corrects_id.clone(),
                })
                .collect(),
            new_choices: batch.choices.clone(),
        });
        let added: Vec<Entry> = answer
            .scores
            .into_iter()
            .map(|new| Entry {
                id: new.id,
                reason: new.reason,
                corrects_id: new.corrects_id,
                ..batch.scores[new.from].clone()
            })
            .collect();
        state.scores.extend(added.iter().cloned());
        state.choices.extend(
            answer
                .choices
                .into_iter()
                .map(|at| batch.choices[at].clone()),
        );
        state.epochs.extend(batch.epoch);
        added
    }

    #[test]
    fn an_append_crosses_as_json() {
        let ask = r#"{"held":1,"keyed":[{"key":"a","id":"qs-1"}],"choices":[],"scores":[{"key":"a","reason":"r","correctsId":null},{"key":"b","reason":"r","correctsId":"a"}],"newChoices":[]}"#;
        assert_eq!(
            super::super::call("append", ask),
            Ok(r#"{"scores":[{"from":1,"id":"qs-2","reason":"r","correctsId":"qs-1"}],"choices":[]}"#.to_owned())
        );
    }

    fn line(seq: i64, area: Area, points: i64, reason: &str) -> Entry {
        record(NewLine {
            seq,
            run_id: "r1".into(),
            area,
            signal: Signal::TaskOutcome,
            points,
            at_epoch_millis: 10,
            choice_ref: "t1".into(),
            reason: reason.into(),
            worker_ref: Some("role:coder".into()),
        })
    }

    #[test]
    fn lines_add_up_by_area() {
        let ask = BreakdownAsk {
            run_id: Some("r1".into()),
            entries: vec![
                line(1, Area::Plan, 3, "Started as written"),
                line(2, Area::WorkerChoice, 2, "Passed first try"),
                line(3, Area::RunEnd, 5, "Finished cleanly"),
            ],
        };
        let out = breakdown(&ask);
        assert_eq!(out.total_points, 10);
        assert_eq!(
            out.by_area.into_iter().collect::<Vec<_>>(),
            vec![(Area::Plan, 3), (Area::WorkerChoice, 2), (Area::RunEnd, 5)]
        );
    }

    #[test]
    fn a_correction_appends_without_rewriting_history() {
        let first = line(1, Area::WorkerChoice, 2, "Passed");
        let mut ask = Correct {
            seq: 2,
            entries: vec![first.clone()],
            original_id: first.id.clone(),
            delta_points: -3,
            at_epoch_millis: 20,
            reason: "Later reverted".into(),
        };
        let corrected = correct(&ask).unwrap();
        assert_eq!(corrected.id, "qs-2");
        assert_eq!(corrected.corrects_id, Some(first.id));
        assert_eq!(corrected.points, -3);
        assert_eq!(corrected.worker_ref, first.worker_ref);
        ask.original_id = "missing".into();
        assert_eq!(correct(&ask), None);
    }

    #[test]
    fn a_keyed_line_is_appended_once_and_a_long_reason_is_cut() {
        let mut state = State::default();
        let mut keyed = line(0, Area::Suggestion, 1, "x");
        keyed.id = String::new();
        keyed.key = Some("k".into());
        keyed.reason = "y".repeat(300);
        let batch = || Batch {
            scores: vec![keyed.clone()],
            ..Batch::default()
        };
        let added = add(&mut state, batch());
        assert_eq!(added[0].id, "qs-1");
        assert_eq!(added[0].reason.len(), MAX_REASON_CHARS);
        assert_eq!(add(&mut state, batch()), Vec::new());
    }
}
