//! Habits of several steps (`HabitSequences.kt`): named operations done in the same order, one after
//! another, in several runs. The order is the order they finished, as observed; a clock is not a
//! dependency graph, and nothing here claims one step caused the next.

use super::formation::{executions, Execution, HabitSettings};
use super::kotlin::KotlinStr;
use super::kotlin::{cmp_utf16, group_by};
use super::trace::ProcedureTrace;
use std::collections::{HashMap, HashSet};

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FormedSequence {
    pub operations: Vec<String>,
    /// Distinct runs in which these ran consecutively, in this order.
    pub runs: usize,
    /// Of those runs, how many had every step complete without being failed or turned back.
    pub clean_runs: usize,
    pub last_seen_at_epoch_millis: i64,
    pub offered: bool,
}

pub const MIN_STEPS: usize = 2;
pub const MAX_STEPS: usize = 6;
pub const MAX_SEQUENCES: usize = 16;
/// The reference of a sequence of action habits an event recalled (`seq:<op>><op>...`).
pub const REF_PREFIX: &str = "seq:";

pub fn ref_of(operations: &[String]) -> String {
    format!("{REF_PREFIX}{}", operations.join(">"))
}

/// The operations a sequence reference names, in order, or none when `reference` is not one.
pub fn operations_of(reference: &str) -> Option<Vec<String>> {
    let rest = reference.strip_prefix(REF_PREFIX)?;
    let parts: Vec<String> = rest.split('>').map(String::from).collect();
    (parts.len() >= MIN_STEPS && parts.iter().all(|p| !p.kblank())).then_some(parts)
}

#[derive(Default)]
struct Tally {
    runs: HashSet<String>,
    clean_runs: HashSet<String>,
    last: Option<i64>,
}

/// The sequences in `traces` that repeat across at least `offer_at_uses` runs.
pub fn form(traces: &[ProcedureTrace], settings: HabitSettings) -> Vec<FormedSequence> {
    form_from(&executions(traces), settings)
}

/// [`form`] from executions already reduced from receipts (one per finished use).
pub fn form_from(list: &[Execution], settings: HabitSettings) -> Vec<FormedSequence> {
    let mut tallies: HashMap<Vec<String>, Tally> = HashMap::new();
    for (run, group) in group_by(list.iter(), |e| e.workflow_id.clone()) {
        let mut ordered = group;
        ordered.sort_by(|a, b| {
            a.at_epoch_millis
                .cmp(&b.at_epoch_millis)
                .then_with(|| cmp_utf16(&a.operation, &b.operation))
        });
        for start in 0..ordered.len() {
            for length in MIN_STEPS..=MAX_STEPS {
                let end = start + length;
                if end > ordered.len() {
                    break;
                }
                let steps = &ordered[start..end];
                // A stretch where two finished at the same instant has an order nobody knows.
                if steps
                    .windows(2)
                    .any(|w| w[0].at_epoch_millis == w[1].at_epoch_millis)
                {
                    break;
                }
                let tally = tallies
                    .entry(steps.iter().map(|s| s.operation.clone()).collect())
                    .or_default();
                tally.runs.insert(run.clone());
                if steps.iter().all(|s| !s.failed) {
                    tally.clean_runs.insert(run.clone());
                }
                let at = steps.last().expect("a window has steps").at_epoch_millis;
                tally.last = Some(tally.last.map_or(at, |l| l.max(at)));
            }
        }
    }

    let frequent: Vec<(&Vec<String>, &Tally)> = tallies
        .iter()
        .filter(|(_, t)| t.runs.len() >= settings.offer_at_uses)
        .collect();
    let mut out: Vec<FormedSequence> = frequent
        .iter()
        .filter(|(window, tally)| {
            !frequent.iter().any(|(other, other_tally)| {
                other.len() > window.len()
                    && other_tally.runs == tally.runs
                    && contains(other, window)
            })
        })
        .map(|(window, tally)| FormedSequence {
            operations: (*window).clone(),
            runs: tally.runs.len(),
            clean_runs: tally.clean_runs.len(),
            last_seen_at_epoch_millis: tally.last.unwrap_or(i64::MIN),
            offered: true,
        })
        .collect();
    out.sort_by(|a, b| {
        b.runs
            .cmp(&a.runs)
            .then(b.operations.len().cmp(&a.operations.len()))
            .then_with(|| cmp_utf16(&a.operations.join(">"), &b.operations.join(">")))
    });
    out.truncate(MAX_SEQUENCES);
    out
}

fn contains(whole: &[String], part: &[String]) -> bool {
    whole.windows(part.len()).any(|w| w == part)
}

#[cfg(test)]
mod tests;
