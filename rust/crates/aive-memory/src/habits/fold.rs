//! Runs folded into their habit (HABITS_AS_MEMORY.md, section 10, "Runs fold into the habit").
//!
//! The runs of one action are one habit, so what a bank keeps of them is one record with their counts, not a record a run.
//! Two runs are the same action when they name the same operation with the same values, in the same place, by the same kind
//! of executor, and ended the same way: completed or failed, and approved, turned back or not reviewed. Values that differ
//! are different records, each with its own count. Nothing is compared by meaning.
//!
//! **What stays exact.** Forming habits and sequences from a folded bank gives what forming them from every receipt would:
//! - *Counts since a decline or a decision.* Runs on either side of the newest decline, the newest decision that let the
//!   habit stand, or the newest override are not added together until a newer one takes its place ([`boundaries`]).
//! - *Recent outcomes.* A record keeps the times of its newest [`RECENT`] runs.
//! - *What was done next.* A record keeps the operations that followed it, each order of them once, up to the longest
//!   sequence ([`MAX_STEPS`]), and how many went cleanly. That is why the bank's newest [`WHOLE`] runs are still whole: what
//!   follows them is not all there yet. A review that comes after that is counted in its own habit, not in this.
//!
//! The record is the newest run's own receipt with the counts of the others. **What is no longer kept** of an older run: its
//! task run, its exact time (unless it is the first or among the newest) and its artifact counts. Its own account of itself is
//! in the memory bank, as it always was.

use super::action::action_habits;
use super::formation::{use_of, Use, RECENT};
use super::group_by;
use super::replay::sha256_hex;
use super::sequences::MAX_STEPS;
use super::trace::*;
use crate::bank::codec::cmp_utf16;

/// The most steps that can follow a run in a sequence.
pub const FOLLOWING: usize = MAX_STEPS - 1;

/// The finished runs a bank keeps whole: as many as can follow another in a sequence, and the one just done, whose review is
/// still to come.
pub const WHOLE: usize = FOLLOWING + 1;

/// A finished run and every receipt it left.
pub(super) struct Run {
    pub used: Use,
    pub receipts: Vec<ProcedureTrace>,
}

impl Run {
    /// Whether the run was an agent's own call, which is reported once and never again.
    pub(super) fn is_agent_call(&self) -> bool {
        self.used.executor_kind == action_habits::EXECUTOR_KIND
    }
}

/// The finished runs among `receipts`, in the order they finished: the order sequences are read in.
pub(super) fn finished(receipts: &[ProcedureTrace]) -> Vec<Run> {
    let named = receipts.iter().filter(|t| {
        t.operation.is_some()
            && t.folded.is_none()
            && !matches!(
                t.phase,
                ProcedureTracePhase::Flag | ProcedureTracePhase::Deliberation
            )
    });
    let mut runs: Vec<Run> = group_by(named, |t| (t.task_run_id.clone(), t.attempt))
        .into_iter()
        .filter_map(|(_, group)| {
            Some(Run {
                used: use_of(&group)?,
                receipts: group.into_iter().cloned().collect(),
            })
        })
        .collect();
    runs.sort_by(|a, b| {
        a.used
            .at
            .cmp(&b.used.at)
            .then_with(|| cmp_utf16(&a.used.operation, &b.used.operation))
    });
    runs
}

/// `runs[index]` as a record of one run. `followed` is whether the runs after it in `runs` are what followed it: false when
/// one that came between is folded already, so that nothing is said to follow what it did not.
pub(super) fn record_of(runs: &[Run], index: usize, followed: bool) -> ProcedureTrace {
    let run = &runs[index];
    let mut next = ProcedureFoldSteps {
        operations: Vec::new(),
        clean: 0,
        at: Vec::new(),
    };
    let mut last = run.used.at;
    let mut clean = true;
    for r in runs[index + 1..]
        .iter()
        .take(FOLLOWING)
        .take_while(|_| followed)
    {
        // Two that finished at the same instant have an order nobody knows.
        if r.used.at == last {
            break;
        }
        last = r.used.at;
        clean &= !r.used.turned_back();
        next.operations.push(r.used.operation.clone());
        next.clean += u32::from(clean);
        next.at.push(r.used.at);
    }
    let ended = |t: &&ProcedureTrace| {
        t.phase != ProcedureTracePhase::Verification
            && matches!(
                t.outcome,
                ProcedureTraceOutcome::Completed
                    | ProcedureTraceOutcome::Failed
                    | ProcedureTraceOutcome::Threw
            )
    };
    let own = run.receipts.iter().filter(ended);
    let mut t = own
        .clone()
        .find(|t| t.phase == ProcedureTracePhase::Reconcile)
        .or_else(|| own.clone().next())
        .expect("a finished run has the receipt that says so")
        .clone();
    t.outcome = if run.used.failed {
        ProcedureTraceOutcome::Failed
    } else {
        ProcedureTraceOutcome::Completed
    };
    t.recorded_at_epoch_millis = run.used.at;
    t.operation = Some(run.used.operation.clone());
    t.slots = run.used.slots.clone();
    t.slots.sort_by(|a, b| cmp_utf16(&a.name, &b.name));
    t.verification = run.used.verification;
    t.environment = run.used.environment.clone();
    t.folded = Some(ProcedureTraceFold {
        uses: 1,
        first_at_epoch_millis: run.used.at,
        newest_at_epoch_millis: vec![run.used.at],
        followed_by: if next.operations.is_empty() {
            Vec::new()
        } else {
            vec![next]
        },
    });
    t
}

/// The fold of a receipt known to be one.
fn fold(t: &ProcedureTrace) -> &ProcedureTraceFold {
    t.folded.as_ref().expect("a folded record")
}

fn fold_mut(t: &mut ProcedureTrace) -> &mut ProcedureTraceFold {
    t.folded.as_mut().expect("a folded record")
}

/// What two runs must share to be the same action, ended the same way.
fn action_of(t: &ProcedureTrace) -> String {
    let mut slots: Vec<String> = t
        .slots
        .iter()
        .map(|s| format!("{}:{:?}={}", s.name, s.kind, s.value))
        .collect();
    slots.sort_unstable();
    [
        t.operation.as_deref().unwrap_or(""),
        &t.executor_kind,
        t.outcome.name(),
        t.verification.name(),
        t.environment.as_deref().unwrap_or(""),
        &slots.join(";"),
    ]
    .join("\n")
}

/// The instants the habit's counts are told apart at: its newest decline, its newest decision that let it stand, its newest
/// override, and the newest override of another habit that names this one instead. `said` holds the bank's whole receipts and
/// `records` the operation's folded ones.
pub(super) fn boundaries(
    operation: &str,
    said: &[ProcedureTrace],
    records: &[ProcedureTrace],
) -> Vec<i64> {
    let about = |t: &&ProcedureTrace| t.operation.as_deref() == Some(operation);
    let decline = said
        .iter()
        .filter(about)
        .chain(records)
        .filter(|t| t.verification == ProcedureTraceVerification::Rejected)
        .map(|t| t.recorded_at_epoch_millis)
        .max();
    let decided = |outcome: ProcedureDeliberationOutcome| {
        said.iter().filter(move |t| {
            t.deliberation
                .as_ref()
                .is_some_and(|d| d.outcome == outcome)
        })
    };
    let stands = decided(ProcedureDeliberationOutcome::Stands)
        .filter(about)
        .map(|t| t.recorded_at_epoch_millis)
        .max();
    let overrides = group_by(decided(ProcedureDeliberationOutcome::Overrides), |t| {
        t.operation.clone()
    });
    let newest = overrides.iter().filter_map(|(of, group)| {
        let t = group.iter().max_by_key(|t| t.recorded_at_epoch_millis)?;
        let names = t.deliberation.as_ref()?.alternative_operation.as_deref() == Some(operation);
        (of.as_deref() == Some(operation) || names).then_some(t.recorded_at_epoch_millis)
    });
    decline.into_iter().chain(stands).chain(newest).collect()
}

/// `records` of one operation with those of the same action, on the same side of every boundary, added together.
pub(super) fn merge(records: Vec<ProcedureTrace>, boundaries: &[i64]) -> Vec<ProcedureTrace> {
    let side = |at: i64| boundaries.iter().filter(|b| at > **b).count();
    group_by(records, |t| {
        (
            action_of(t),
            side(fold(t).first_at_epoch_millis),
            side(t.recorded_at_epoch_millis),
        )
    })
    .into_iter()
    .map(|(_, group)| {
        let mut group = group.into_iter();
        let first = group.next().expect("a group is not empty");
        group.fold(first, add)
    })
    .collect()
}

/// Two records of the same action as one.
fn add(a: ProcedureTrace, b: ProcedureTrace) -> ProcedureTrace {
    let (mut newer, older) = if b.recorded_at_epoch_millis >= a.recorded_at_epoch_millis {
        (b, a)
    } else {
        (a, b)
    };
    let from = older.folded.expect("a folded record");
    let into = fold_mut(&mut newer);
    into.uses += from.uses;
    into.first_at_epoch_millis = into.first_at_epoch_millis.min(from.first_at_epoch_millis);
    into.newest_at_epoch_millis
        .extend(from.newest_at_epoch_millis);
    into.newest_at_epoch_millis
        .sort_unstable_by_key(|at| std::cmp::Reverse(*at));
    into.newest_at_epoch_millis.truncate(RECENT);
    for steps in from.followed_by {
        let held = into
            .followed_by
            .iter_mut()
            .find(|held| held.operations == steps.operations);
        match held {
            Some(held) => {
                held.clean = held.clean.max(steps.clean);
                for (x, y) in held.at.iter_mut().zip(&steps.at) {
                    *x = (*x).max(*y);
                }
            }
            None => into.followed_by.push(steps),
        }
    }
    newer
}

/// Counts a review that came after its run was folded: one use moves from the newest record of the action that `was`
/// (not reviewed, or approved) to one that says what the review said, at the time it was said. False when no record is that
/// action, and `records` is as it was. Which of a record's times was the run's is not known, so its times stay.
/// The record it leaves may have been that run's receipt; it then goes by an id of its own, since a run has one record.
pub(super) fn review(
    records: &mut Vec<ProcedureTrace>,
    review: &ProcedureTrace,
    was: ProcedureTraceVerification,
) -> bool {
    let mut wanted = review.clone();
    wanted.verification = was;
    wanted.outcome = ProcedureTraceOutcome::Completed;
    let action = action_of(&wanted);
    let Some(index) = (0..records.len())
        .filter(|i| action_of(&records[*i]) == action)
        .max_by_key(|i| records[*i].recorded_at_epoch_millis)
    else {
        return false;
    };
    let mut reviewed = records[index].clone();
    let at = review.recorded_at_epoch_millis;
    reviewed.verification = review.verification;
    reviewed.recorded_at_epoch_millis = at;
    reviewed.task_run_id = review.task_run_id.clone();
    reviewed.task_definition_id = review.task_definition_id.clone();
    reviewed.attempt = review.attempt;
    let followed_by = if fold(&reviewed).uses == 1 {
        records
            .remove(index)
            .folded
            .expect("a folded record")
            .followed_by
    } else {
        let record = &mut records[index];
        if record.task_run_id == review.task_run_id && record.attempt == review.attempt {
            let digest = sha256_hex(record.receipt_key().as_bytes());
            record.task_run_id = format!("fold:{}", &digest[..16]);
        }
        let left = fold_mut(record);
        left.uses -= 1;
        left.newest_at_epoch_millis.truncate(left.uses as usize);
        Vec::new()
    };
    reviewed.folded = Some(ProcedureTraceFold {
        uses: 1,
        first_at_epoch_millis: at,
        newest_at_epoch_millis: vec![at],
        followed_by,
    });
    records.push(reviewed);
    true
}

#[cfg(test)]
mod tests;
