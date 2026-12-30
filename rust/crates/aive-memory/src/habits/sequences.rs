//! Habits of several steps (`HabitSequences.kt`): named operations done in the same order, one after
//! another, in several runs. The order is the order they finished, as observed; a clock is not a
//! dependency graph, and nothing here claims one step caused the next.

use super::formation::{executions, Execution, HabitSettings};
use super::group_by;
use super::trace::ProcedureTrace;
use crate::bank::codec::cmp_utf16;
use crate::text::is_blank;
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
/// The reference of a sequence of action habits an event recalled (`seq:<op>><op>...`).
pub const REF_PREFIX: &str = "seq:";

pub fn ref_of(operations: &[String]) -> String {
    format!("{REF_PREFIX}{}", operations.join(">"))
}

/// The operations a sequence reference names, in order, or none when `reference` is not one.
pub fn operations_of(reference: &str) -> Option<Vec<String>> {
    let rest = reference.strip_prefix(REF_PREFIX)?;
    let parts: Vec<String> = rest.split('>').map(String::from).collect();
    (parts.len() >= MIN_STEPS && parts.iter().all(|p| !is_blank(p))).then_some(parts)
}

#[derive(Default)]
struct Tally {
    runs: HashSet<String>,
    clean_runs: HashSet<String>,
    last: Option<i64>,
    /// The distinct operations seen at each step, when asked for (the slotted view).
    variants: Vec<HashSet<String>>,
}

/// The sequences in `traces` that repeat across at least `offer_at_uses` runs.
pub fn form(traces: &[ProcedureTrace], settings: HabitSettings) -> Vec<FormedSequence> {
    form_from(&executions(traces), settings)
}

/// [`form`] from executions already reduced from receipts (one per finished use).
pub fn form_from(list: &[Execution], settings: HabitSettings) -> Vec<FormedSequence> {
    let tallies = tally(list, &|operation| operation.to_string(), false);
    maximal(&tallies, settings, |_, _| true)
        .into_iter()
        .map(|(operations, runs, clean_runs, last)| FormedSequence {
            operations,
            runs,
            clean_runs,
            last_seen_at_epoch_millis: last,
            offered: true,
        })
        .collect()
}

/// A multi-step macro whose steps are frames, not exact calls (a tool and its argument names): the same
/// frames, in the same order, in several runs, whatever the arguments were. At least one step took more
/// than one exact call across those runs; a chain of exactly repeated calls is a [`FormedSequence`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SlottedSequence {
    pub frames: Vec<String>,
    pub runs: usize,
    pub clean_runs: usize,
    pub last_seen_at_epoch_millis: i64,
}

/// The slotted sequences in `list`. `frame_of` names the frame of an operation, or none when it is not a
/// call whose body is known: such an operation is a step no frame can stand for, so a window holding it is
/// not formed.
pub fn form_slotted(
    list: &[Execution],
    frame_of: &dyn Fn(&str) -> Option<String>,
    settings: HabitSettings,
) -> Vec<SlottedSequence> {
    let tallies = tally(
        list,
        &|operation| frame_of(operation).unwrap_or_else(|| format!("\u{0}{operation}")),
        true,
    );
    maximal(&tallies, settings, |window, t| {
        window.iter().all(|f| !f.starts_with('\u{0}')) && t.variants.iter().any(|v| v.len() >= 2)
    })
    .into_iter()
    .map(|(frames, runs, clean_runs, last)| SlottedSequence {
        frames,
        runs,
        clean_runs,
        last_seen_at_epoch_millis: last,
    })
    .collect()
}

/// An operation, whether it was turned back, and when it finished.
type Step<'a> = (&'a str, bool, i64);

fn step_of(e: &Execution) -> Step<'_> {
    (&e.operation, e.failed, e.at_epoch_millis)
}

fn tally(
    list: &[Execution],
    key: &dyn Fn(&str) -> String,
    track_variants: bool,
) -> HashMap<Vec<String>, Tally> {
    let mut tallies: HashMap<Vec<String>, Tally> = HashMap::new();
    // One stretch of steps done one after another, each its operation, whether it was turned back, and when it finished.
    let mut count = |run: &str, steps: &[Step]| {
        let tally = tallies
            .entry(steps.iter().map(|s| key(s.0)).collect())
            .or_default();
        if track_variants {
            tally.variants.resize_with(steps.len(), HashSet::new);
            for (slot, s) in tally.variants.iter_mut().zip(steps) {
                slot.insert(s.0.to_string());
            }
        }
        tally.runs.insert(run.to_string());
        if steps.iter().all(|s| !s.1) {
            tally.clean_runs.insert(run.to_string());
        }
        let at = steps.last().expect("a window has steps").2;
        tally.last = Some(tally.last.map_or(at, |l| l.max(at)));
    };
    for (run, group) in group_by(list.iter(), |e| e.workflow_id.clone()) {
        let (folded, mut ordered): (Vec<&Execution>, Vec<&Execution>) =
            group.into_iter().partition(|e| e.followed_by.is_some());
        ordered.sort_by(|a, b| {
            a.at_epoch_millis
                .cmp(&b.at_epoch_millis)
                .then_with(|| cmp_utf16(&a.operation, &b.operation))
        });
        let whole: Vec<Step> = ordered.into_iter().map(step_of).collect();
        for start in 0..whole.len() {
            for length in MIN_STEPS..=MAX_STEPS {
                let end = start + length;
                if end > whole.len() {
                    break;
                }
                let steps = &whole[start..end];
                // A stretch where two finished at the same instant has an order nobody knows.
                if steps.windows(2).any(|w| w[0].2 == w[1].2) {
                    break;
                }
                count(&run, steps);
            }
        }
        // A folded run starts the same stretches: it kept what followed it.
        for e in folded {
            for followed in e.followed_by.iter().flatten() {
                let mut steps = vec![step_of(e)];
                for (i, (operation, at)) in followed.operations.iter().zip(&followed.at).enumerate()
                {
                    steps.push((operation, i >= followed.clean as usize, *at));
                    count(&run, &steps);
                }
            }
        }
    }

    tallies
}

type Formed = (Vec<String>, usize, usize, i64);

/// The frequent windows `keep` accepts, minus any inside a longer one seen in exactly the same runs, in the
/// order they are offered.
fn maximal(
    tallies: &HashMap<Vec<String>, Tally>,
    settings: HabitSettings,
    keep: impl Fn(&[String], &Tally) -> bool,
) -> Vec<Formed> {
    let frequent: Vec<(&Vec<String>, &Tally)> = tallies
        .iter()
        .filter(|(w, t)| t.runs.len() >= settings.offer_at_uses && keep(w, t))
        .collect();
    let mut out: Vec<Formed> = frequent
        .iter()
        .filter(|(window, tally)| {
            !frequent.iter().any(|(other, other_tally)| {
                other.len() > window.len()
                    && other_tally.runs == tally.runs
                    && contains(other, window)
            })
        })
        .map(|(window, tally)| {
            (
                (*window).clone(),
                tally.runs.len(),
                tally.clean_runs.len(),
                tally.last.unwrap_or(i64::MIN),
            )
        })
        .collect();
    out.sort_by(|a, b| {
        b.1.cmp(&a.1)
            .then(b.0.len().cmp(&a.0.len()))
            .then_with(|| cmp_utf16(&a.0.join(">"), &b.0.join(">")))
    });
    out
}

fn contains(whole: &[String], part: &[String]) -> bool {
    whole.windows(part.len()).any(|w| w == part)
}

#[cfg(test)]
mod tests;
